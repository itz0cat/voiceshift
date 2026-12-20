#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <vector>

#include "../audio_engine.h"

namespace {
constexpr double kPi = 3.14159265358979323846;

double estimateFrequencyZeroCrossing(const std::vector<int16_t>& samples, int sampleRate, int skipSamples) {
    int crossings = 0;
    const int n = static_cast<int>(samples.size());
    if (skipSamples >= n - 2) return 0.0;
    for (int i = skipSamples + 1; i < n; ++i) {
        if (samples[i - 1] <= 0 && samples[i] > 0) {
            crossings++;
        }
    }
    const double durationSec = static_cast<double>(n - skipSamples) / static_cast<double>(sampleRate);
    return static_cast<double>(crossings) / durationSec;
}

std::vector<int16_t> generateSine(double freqHz, int sampleRate, double durationSec) {
    const int n = static_cast<int>(sampleRate * durationSec);
    std::vector<int16_t> buf(static_cast<size_t>(n));
    for (int i = 0; i < n; ++i) {
        double s = std::sin(2.0 * kPi * freqHz * static_cast<double>(i) / static_cast<double>(sampleRate));
        buf[static_cast<size_t>(i)] = static_cast<int16_t>(lrint(s * 16000.0));
    }
    return buf;
}

bool runPitchCase(const char* name, float pitchSemi, double inputHz, int sampleRate, double toleranceRatio) {
    voiceshift::VoiceShiftEngine engine;
    const int blockFrames = 480; // 10ms at 48kHz
    engine.configure(sampleRate, 1, blockFrames);
    engine.setParams(true, static_cast<int>(voiceshift::Preset::High), pitchSemi, 0.0f);

    std::vector<int16_t> signal = generateSine(inputHz, sampleRate, 1.0);
    for (size_t offset = 0; offset + blockFrames <= signal.size(); offset += blockFrames) {
        engine.processPcm16InPlace(signal.data() + offset, blockFrames);
    }

    // Skip the first 250ms so SoundTouch latency priming settles before measuring.
    const int skip = sampleRate / 4;
    const double measuredHz = estimateFrequencyZeroCrossing(signal, sampleRate, skip);
    const double expectedHz = inputHz * std::pow(2.0, static_cast<double>(pitchSemi) / 12.0);
    const double relErr = std::fabs(measuredHz - expectedHz) / expectedHz;

    std::printf("[%s] in=%.1f Hz, pitch=%+.1f st, expected=%.1f Hz, measured=%.1f Hz, err=%.2f%%\n",
                name, inputHz, pitchSemi, expectedHz, measuredHz, relErr * 100.0);

    return relErr <= toleranceRatio;
}

bool runBypassCase() {
    voiceshift::VoiceShiftEngine engine;
    const int sampleRate = 48000;
    const int blockFrames = 480;
    engine.configure(sampleRate, 1, blockFrames);
    engine.setParams(false, static_cast<int>(voiceshift::Preset::Off), 12.0f, 6.0f);

    std::vector<int16_t> orig = generateSine(440.0, sampleRate, 0.25);
    std::vector<int16_t> out = orig;
    for (size_t offset = 0; offset + blockFrames <= out.size(); offset += blockFrames) {
        engine.processPcm16InPlace(out.data() + offset, blockFrames);
    }

    for (size_t i = 0; i < orig.size(); ++i) {
        if (orig[i] != out[i]) {
            std::printf("[bypass] FAIL: sample %zu modified (%d != %d)\n", i, orig[i], out[i]);
            return false;
        }
    }
    std::printf("[bypass] PASS: bit-exact pass-through verified\n");
    return true;
}
} // namespace

int main() {
    bool ok = true;
    ok &= runBypassCase();
    ok &= runPitchCase("up_12st_48k", 12.0f, 440.0, 48000, 0.08);
    ok &= runPitchCase("down_12st_48k", -12.0f, 440.0, 48000, 0.08);
    ok &= runPitchCase("up_7st_48k", 7.0f, 440.0, 48000, 0.08);
    ok &= runPitchCase("up_5st_16k", 5.0f, 440.0, 16000, 0.10);
    if (!ok) {
        std::fprintf(stderr, "One or more pitch tests FAILED.\n");
        return 1;
    }
    std::printf("All native pitch tests PASSED.\n");
    return 0;
}
