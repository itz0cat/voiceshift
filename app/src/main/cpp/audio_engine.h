#pragma once

#include <atomic>
#include <cstdint>
#include <mutex>
#include <vector>

namespace soundtouch {
class SoundTouch;
}

namespace voiceshift {

enum class Preset : int {
    Off = 0,
    Deep = 1,
    High = 2,
    Chipmunk = 3,
    Robot = 4,
    Radio = 5,
    Whisper = 6,
};

struct PresetParams {
    float pitchSemitones;
    float formantShift;     // -6.0 .. +6.0 (spectral tilt / vocal-tract approx)
    float ringModHz;        // 0 = disabled
    float ringModMix;       // 0..1
    bool radioFilter;       // bandpass + soft clip
    float radioDrive;       // soft-clip drive
    float whisperMix;       // 0..1 noise blend
    bool bypass;
};

PresetParams getPresetParams(Preset preset);

// Lightweight biquad filter (Direct Form II transposed).
struct Biquad {
    float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f;
    float a1 = 0.0f, a2 = 0.0f;
    float z1[2] = {0.0f, 0.0f};
    float z2[2] = {0.0f, 0.0f};

    void reset();
    void setHighPass(float sampleRate, float freq, float q);
    void setLowPass(float sampleRate, float freq, float q);
    void setLowShelf(float sampleRate, float freq, float gainDb, float slope = 1.0f);
    void setHighShelf(float sampleRate, float freq, float gainDb, float slope = 1.0f);
    void setPeaking(float sampleRate, float freq, float q, float gainDb);
    float process(float x, int ch);
};

class VoiceShiftEngine {
public:
    VoiceShiftEngine();
    ~VoiceShiftEngine();

    VoiceShiftEngine(const VoiceShiftEngine&) = delete;
    VoiceShiftEngine& operator=(const VoiceShiftEngine&) = delete;

    // Pre-allocates all working buffers and configures SoundTouch + filters.
    // Must be called when format changes; safe to call before audio starts.
    void configure(int sampleRate, int channels, int maxFrames);

    // Updates runtime effect parameters atomically (no lock / no allocation).
    void setParams(bool enabled, int presetId, float pitchSemitones, float formantShift);

    // Processes interleaved PCM16 audio in place.
    // Zero allocations in the audio callback path.
    // Returns number of bytes processed (always equals numBytes on pass-through).
    int processPcm16InPlace(int16_t* pcm, int numSamples);

    int sampleRate() const { return sampleRate_; }
    int channels() const { return channels_; }
    bool isBypassed() const { return bypass_.load(std::memory_order_relaxed); }

private:
    void applyAudioParamsIfDirty(bool force = false);
    void updateFormantFilters(float formantShift);
    float nextNoise();

    std::mutex configMutex_;
    soundtouch::SoundTouch* st_ = nullptr;

    int sampleRate_ = 48000;
    int channels_ = 1;
    int maxFrames_ = 2048;
    int maxSamples_ = 2048;

    // Pre-allocated buffers (never resized in processPcm16InPlace).
    std::vector<float> inFloat_;
    std::vector<float> outFloat_;
    std::vector<float> ringBuf_;
    int ringCap_ = 0;
    int ringRead_ = 0;
    int ringWrite_ = 0;
    int ringCount_ = 0;

    // Lock-free parameter state read first on every callback.
    std::atomic<bool> bypass_{true};
    std::atomic<bool> enabled_{false};
    std::atomic<int> presetId_{0};
    std::atomic<float> pitchSemitones_{0.0f};
    std::atomic<float> formantShift_{0.0f};
    std::atomic<uint32_t> paramVersion_{1};
    uint32_t appliedVersion_{0};

    // Active DSP state (audio thread).
    PresetParams activeParams_{};
    float activePitch_ = 0.0f;
    float activeFormant_ = 0.0f;
    float ringPhase_ = 0.0f;
    float envFollower_ = 0.0f;
    uint32_t rngState_ = 0x12345678u;

    // Filters (pre-allocated).
    Biquad radioHp_;
    Biquad radioLp_;
    Biquad whisperHp_;
    Biquad formantLowShelf_;
    Biquad formantHighShelf_;
    Biquad formantPeak_;
    bool filtersConfigured_ = false;
};

} // namespace voiceshift
