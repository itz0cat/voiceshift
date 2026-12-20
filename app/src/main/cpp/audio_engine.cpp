#include "audio_engine.h"

#include <SoundTouch.h>

#include <algorithm>
#include <cmath>
#include <cstring>

namespace voiceshift {

namespace {
constexpr float kPi = 3.14159265358979323846f;
constexpr float kTwoPi = 6.28318530717958647692f;
constexpr float kInv32768 = 1.0f / 32768.0f;
constexpr float kMaxInt16 = 32767.0f;
constexpr float kMinInt16 = -32768.0f;

inline float clampf(float v, float lo, float hi) {
    return std::max(lo, std::min(hi, v));
}

inline int16_t floatToPcm16(float x) {
    float s = clampf(x * 32767.0f, kMinInt16, kMaxInt16);
    return static_cast<int16_t>(lrintf(s));
}
} // namespace

PresetParams getPresetParams(Preset preset) {
    switch (preset) {
        case Preset::Deep:
            return {-4.5f, -3.0f, 0.0f, 0.0f, false, 1.0f, 0.0f, false};
        case Preset::High:
            return {4.5f, 2.5f, 0.0f, 0.0f, false, 1.0f, 0.0f, false};
        case Preset::Chipmunk:
            return {9.5f, 5.0f, 0.0f, 0.0f, false, 1.0f, 0.0f, false};
        case Preset::Robot:
            return {-1.5f, 0.0f, 55.0f, 0.85f, false, 1.0f, 0.0f, false};
        case Preset::Radio:
            return {0.0f, 0.0f, 0.0f, 0.0f, true, 2.6f, 0.0f, false};
        case Preset::Whisper:
            return {1.0f, 1.5f, 0.0f, 0.0f, false, 1.0f, 0.72f, false};
        case Preset::Off:
        default:
            return {0.0f, 0.0f, 0.0f, 0.0f, false, 1.0f, 0.0f, true};
    }
}

void Biquad::reset() {
    z1[0] = z1[1] = 0.0f;
    z2[0] = z2[1] = 0.0f;
}

void Biquad::setHighPass(float sampleRate, float freq, float q) {
    freq = clampf(freq, 20.0f, sampleRate * 0.45f);
    const float w0 = kTwoPi * freq / sampleRate;
    const float cosw = std::cos(w0);
    const float alpha = std::sin(w0) / (2.0f * q);
    const float a0 = 1.0f + alpha;
    b0 = ((1.0f + cosw) * 0.5f) / a0;
    b1 = (-(1.0f + cosw)) / a0;
    b2 = ((1.0f + cosw) * 0.5f) / a0;
    a1 = (-2.0f * cosw) / a0;
    a2 = (1.0f - alpha) / a0;
}

void Biquad::setLowPass(float sampleRate, float freq, float q) {
    freq = clampf(freq, 20.0f, sampleRate * 0.45f);
    const float w0 = kTwoPi * freq / sampleRate;
    const float cosw = std::cos(w0);
    const float alpha = std::sin(w0) / (2.0f * q);
    const float a0 = 1.0f + alpha;
    b0 = ((1.0f - cosw) * 0.5f) / a0;
    b1 = (1.0f - cosw) / a0;
    b2 = ((1.0f - cosw) * 0.5f) / a0;
    a1 = (-2.0f * cosw) / a0;
    a2 = (1.0f - alpha) / a0;
}

void Biquad::setLowShelf(float sampleRate, float freq, float gainDb, float slope) {
    freq = clampf(freq, 20.0f, sampleRate * 0.45f);
    const float A = std::pow(10.0f, gainDb / 40.0f);
    const float w0 = kTwoPi * freq / sampleRate;
    const float cosw = std::cos(w0);
    const float sinw = std::sin(w0);
    const float alpha = sinw * 0.5f * std::sqrt((A + 1.0f / A) * (1.0f / slope - 1.0f) + 2.0f);
    const float twoSqrtAAlpha = 2.0f * std::sqrt(A) * alpha;
    const float a0 = (A + 1.0f) + (A - 1.0f) * cosw + twoSqrtAAlpha;
    b0 = (A * ((A + 1.0f) - (A - 1.0f) * cosw + twoSqrtAAlpha)) / a0;
    b1 = (2.0f * A * ((A - 1.0f) - (A + 1.0f) * cosw)) / a0;
    b2 = (A * ((A + 1.0f) - (A - 1.0f) * cosw - twoSqrtAAlpha)) / a0;
    a1 = (-2.0f * ((A - 1.0f) + (A + 1.0f) * cosw)) / a0;
    a2 = ((A + 1.0f) + (A - 1.0f) * cosw - twoSqrtAAlpha) / a0;
}

void Biquad::setHighShelf(float sampleRate, float freq, float gainDb, float slope) {
    freq = clampf(freq, 20.0f, sampleRate * 0.45f);
    const float A = std::pow(10.0f, gainDb / 40.0f);
    const float w0 = kTwoPi * freq / sampleRate;
    const float cosw = std::cos(w0);
    const float sinw = std::sin(w0);
    const float alpha = sinw * 0.5f * std::sqrt((A + 1.0f / A) * (1.0f / slope - 1.0f) + 2.0f);
    const float twoSqrtAAlpha = 2.0f * std::sqrt(A) * alpha;
    const float a0 = (A + 1.0f) - (A - 1.0f) * cosw + twoSqrtAAlpha;
    b0 = (A * ((A + 1.0f) + (A - 1.0f) * cosw + twoSqrtAAlpha)) / a0;
    b1 = (-2.0f * A * ((A - 1.0f) + (A + 1.0f) * cosw)) / a0;
    b2 = (A * ((A + 1.0f) + (A - 1.0f) * cosw - twoSqrtAAlpha)) / a0;
    a1 = (2.0f * ((A - 1.0f) - (A + 1.0f) * cosw)) / a0;
    a2 = ((A + 1.0f) - (A - 1.0f) * cosw - twoSqrtAAlpha) / a0;
}

void Biquad::setPeaking(float sampleRate, float freq, float q, float gainDb) {
    freq = clampf(freq, 20.0f, sampleRate * 0.45f);
    const float A = std::pow(10.0f, gainDb / 40.0f);
    const float w0 = kTwoPi * freq / sampleRate;
    const float cosw = std::cos(w0);
    const float alpha = std::sin(w0) / (2.0f * q);
    const float a0 = 1.0f + alpha / A;
    b0 = (1.0f + alpha * A) / a0;
    b1 = (-2.0f * cosw) / a0;
    b2 = (1.0f - alpha * A) / a0;
    a1 = (-2.0f * cosw) / a0;
    a2 = (1.0f - alpha / A) / a0;
}

float Biquad::process(float x, int ch) {
    const int idx = (ch & 1);
    const float y = b0 * x + z1[idx];
    z1[idx] = b1 * x - a1 * y + z2[idx];
    z2[idx] = b2 * x - a2 * y;
    return y;
}

VoiceShiftEngine::VoiceShiftEngine() {
    st_ = new soundtouch::SoundTouch();
    configure(48000, 1, 2048);
    setParams(false, static_cast<int>(Preset::Off), 0.0f, 0.0f);
}

VoiceShiftEngine::~VoiceShiftEngine() {
    delete st_;
    st_ = nullptr;
}

void VoiceShiftEngine::configure(int sampleRate, int channels, int maxFrames) {
    std::lock_guard<std::mutex> lock(configMutex_);

    if (sampleRate < 8000 || sampleRate > 192000) sampleRate = 48000;
    if (channels < 1 || channels > 2) channels = 1;
    if (maxFrames < 64) maxFrames = 64;
    if (maxFrames > 8192) maxFrames = 8192;

    sampleRate_ = sampleRate;
    channels_ = channels;
    maxFrames_ = maxFrames;
    maxSamples_ = maxFrames_ * channels_;

    // Pre-allocate all buffers outside the hot audio callback path.
    inFloat_.assign(static_cast<size_t>(maxSamples_), 0.0f);
    outFloat_.assign(static_cast<size_t>(maxSamples_), 0.0f);

    // Ring buffer holds ~120ms max to absorb SoundTouch burstiness with zero alloc.
    ringCap_ = std::max(maxSamples_ * 8, (sampleRate_ / 8) * channels_);
    ringBuf_.assign(static_cast<size_t>(ringCap_), 0.0f);
    ringRead_ = 0;
    ringWrite_ = 0;
    ringCount_ = 0;

    if (st_) {
        st_->clear();
        st_->setSampleRate(static_cast<uint32_t>(sampleRate_));
        st_->setChannels(static_cast<uint32_t>(channels_));

        // Low-latency WSOLA tuning (< 40 ms target added latency).
        st_->setSetting(SETTING_USE_QUICKSEEK, 1);
        st_->setSetting(SETTING_USE_AA_FILTER, 0);
        st_->setSetting(SETTING_SEQUENCE_MS, 20);
        st_->setSetting(SETTING_SEEKWINDOW_MS, 8);
        st_->setSetting(SETTING_OVERLAP_MS, 4);
    }

    radioHp_.reset();
    radioLp_.reset();
    whisperHp_.reset();
    formantLowShelf_.reset();
    formantHighShelf_.reset();
    formantPeak_.reset();

    radioHp_.setHighPass(static_cast<float>(sampleRate_), 380.0f, 0.707f);
    radioLp_.setLowPass(static_cast<float>(sampleRate_), 2800.0f, 0.707f);
    whisperHp_.setHighPass(static_cast<float>(sampleRate_), 1100.0f, 0.707f);
    filtersConfigured_ = true;

    ringPhase_ = 0.0f;
    envFollower_ = 0.0f;

    applyAudioParamsIfDirty(true);
}

void VoiceShiftEngine::setParams(bool enabled, int presetId, float pitchSemitones, float formantShift) {
    presetId = std::max(0, std::min(6, presetId));
    pitchSemitones = clampf(pitchSemitones, -12.0f, 12.0f);
    formantShift = clampf(formantShift, -6.0f, 6.0f);

    const bool shouldBypass = (!enabled) || (presetId == static_cast<int>(Preset::Off));

    enabled_.store(enabled, std::memory_order_relaxed);
    presetId_.store(presetId, std::memory_order_relaxed);
    pitchSemitones_.store(pitchSemitones, std::memory_order_relaxed);
    formantShift_.store(formantShift, std::memory_order_relaxed);
    bypass_.store(shouldBypass, std::memory_order_release);
    paramVersion_.fetch_add(1, std::memory_order_release);
}

void VoiceShiftEngine::updateFormantFilters(float formantShift) {
    const float sr = static_cast<float>(sampleRate_);
    const float norm = clampf(formantShift, -6.0f, 6.0f) / 6.0f; // -1..+1
    // Lightweight spectral-tilt / vocal-tract formant approximation.
    const float lowGainDb = -norm * 5.5f;
    const float highGainDb = norm * 5.5f;
    const float peakFreq = clampf(950.0f + norm * 420.0f, 450.0f, 1800.0f);
    const float peakDb = norm * 3.5f;

    formantLowShelf_.setLowShelf(sr, 260.0f, lowGainDb);
    formantHighShelf_.setHighShelf(sr, 2400.0f, highGainDb);
    formantPeak_.setPeaking(sr, peakFreq, 1.4f, peakDb);
}

void VoiceShiftEngine::applyAudioParamsIfDirty(bool force) {
    const uint32_t ver = paramVersion_.load(std::memory_order_acquire);
    if (!force && ver == appliedVersion_) {
        return;
    }
    appliedVersion_ = ver;

    const Preset preset = static_cast<Preset>(presetId_.load(std::memory_order_relaxed));
    PresetParams p = getPresetParams(preset);
    activeParams_ = p;

    // User sliders override/offset preset pitch & formant cleanly.
    activePitch_ = clampf(pitchSemitones_.load(std::memory_order_relaxed), -12.0f, 12.0f);
    activeFormant_ = clampf(formantShift_.load(std::memory_order_relaxed), -6.0f, 6.0f);

    if (st_) {
        st_->setPitchSemiTones(activePitch_);
        st_->setTempo(1.0f);
        st_->setRate(1.0f);
    }
    if (filtersConfigured_) {
        updateFormantFilters(activeFormant_);
    }
}

float VoiceShiftEngine::nextNoise() {
    // Fast xorshift32 PRNG in [-1, 1] with zero allocations.
    uint32_t x = rngState_;
    x ^= x << 13;
    x ^= x >> 17;
    x ^= x << 5;
    rngState_ = x;
    return (static_cast<float>(x & 0x00FFFFFFu) / 8388608.0f) - 1.0f;
}

int VoiceShiftEngine::processPcm16InPlace(int16_t* pcm, int numSamples) {
    // First check: bypass flag costs near-zero CPU when Off.
    if (bypass_.load(std::memory_order_acquire) || pcm == nullptr || numSamples <= 0) {
        return numSamples;
    }

    // Never block the real-time audio thread if reconfiguring; pass through untouched.
    std::unique_lock<std::mutex> lock(configMutex_, std::try_to_lock);
    if (!lock.owns_lock() || st_ == nullptr || channels_ <= 0) {
        return numSamples;
    }

    if (numSamples > maxSamples_) {
        // Larger than pre-allocated buffer; pass through untouched to avoid allocations.
        return numSamples;
    }

    applyAudioParamsIfDirty(false);
    if (activeParams_.bypass) {
        return numSamples;
    }

    const int frames = numSamples / channels_;
    if (frames <= 0) {
        return numSamples;
    }
    const int validSamples = frames * channels_;

    // 1. Convert PCM16 -> float in pre-allocated buffer.
    for (int i = 0; i < validSamples; ++i) {
        inFloat_[static_cast<size_t>(i)] = static_cast<float>(pcm[i]) * kInv32768;
    }

    // 2. Pitch shift via SoundTouch if pitch != 0.
    const bool usePitchShift = (std::fabs(activePitch_) >= 0.05f);
    if (usePitchShift) {
        st_->putSamples(inFloat_.data(), static_cast<uint32_t>(frames));

        // Drain available SoundTouch output into pre-allocated ring buffer.
        while (true) {
            const uint32_t spaceSamples = static_cast<uint32_t>(ringCap_ - ringCount_);
            const uint32_t spaceFrames = spaceSamples / static_cast<uint32_t>(channels_);
            if (spaceFrames == 0) {
                break;
            }
            const uint32_t toRead = std::min(spaceFrames, static_cast<uint32_t>(maxFrames_));
            const uint32_t got = st_->receiveSamples(outFloat_.data(), toRead);
            if (got == 0) {
                break;
            }
            const int gotSamples = static_cast<int>(got) * channels_;
            for (int i = 0; i < gotSamples; ++i) {
                ringBuf_[static_cast<size_t>(ringWrite_)] = outFloat_[static_cast<size_t>(i)];
                ringWrite_++;
                if (ringWrite_ >= ringCap_) ringWrite_ = 0;
            }
            ringCount_ += gotSamples;
        }

        // Pull exactly validSamples from ring buffer. During initial latency priming,
        // fall back smoothly to input samples so the call never cuts out.
        if (ringCount_ >= validSamples) {
            for (int i = 0; i < validSamples; ++i) {
                outFloat_[static_cast<size_t>(i)] = ringBuf_[static_cast<size_t>(ringRead_)];
                ringRead_++;
                if (ringRead_ >= ringCap_) ringRead_ = 0;
            }
            ringCount_ -= validSamples;
        } else {
            const int avail = ringCount_;
            const int pad = validSamples - avail;
            for (int i = 0; i < pad; ++i) {
                outFloat_[static_cast<size_t>(i)] = inFloat_[static_cast<size_t>(i)];
            }
            for (int i = 0; i < avail; ++i) {
                outFloat_[static_cast<size_t>(pad + i)] = ringBuf_[static_cast<size_t>(ringRead_)];
                ringRead_++;
                if (ringRead_ >= ringCap_) ringRead_ = 0;
            }
            ringCount_ = 0;
        }
    } else {
        std::memcpy(outFloat_.data(), inFloat_.data(), static_cast<size_t>(validSamples) * sizeof(float));
    }

    // 3. Apply formant tilt, Robot ring-mod, Radio bandpass+distortion, Whisper noise-blend.
    const bool useFormant = (std::fabs(activeFormant_) >= 0.1f);
    const bool useRobot = (activeParams_.ringModHz > 0.0f && activeParams_.ringModMix > 0.0f);
    const bool useRadio = activeParams_.radioFilter;
    const bool useWhisper = (activeParams_.whisperMix > 0.0f);

    const float phaseInc = useRobot ? (kTwoPi * activeParams_.ringModHz / static_cast<float>(sampleRate_)) : 0.0f;

    for (int f = 0; f < frames; ++f) {
        float carrier = 1.0f;
        if (useRobot) {
            carrier = std::sin(ringPhase_);
            ringPhase_ += phaseInc;
            if (ringPhase_ >= kTwoPi) ringPhase_ -= kTwoPi;
        }

        for (int ch = 0; ch < channels_; ++ch) {
            const int idx = f * channels_ + ch;
            float s = outFloat_[static_cast<size_t>(idx)];

            if (useFormant) {
                s = formantLowShelf_.process(s, ch);
                s = formantHighShelf_.process(s, ch);
                s = formantPeak_.process(s, ch);
            }

            if (useRobot) {
                const float mod = s * carrier;
                s = s * (1.0f - activeParams_.ringModMix) + mod * activeParams_.ringModMix;
            }

            if (useRadio) {
                s = radioHp_.process(s, ch);
                s = radioLp_.process(s, ch);
                s = std::tanh(s * activeParams_.radioDrive) * 0.92f;
            }

            if (useWhisper) {
                const float absS = std::fabs(s);
                envFollower_ = envFollower_ * 0.992f + absS * 0.008f;
                const float n = whisperHp_.process(nextNoise(), ch) * std::min(1.0f, envFollower_ * 3.8f);
                s = s * (1.0f - activeParams_.whisperMix) + n * activeParams_.whisperMix;
            }

            pcm[idx] = floatToPcm16(s);
        }
    }

    return numSamples;
}

} // namespace voiceshift
