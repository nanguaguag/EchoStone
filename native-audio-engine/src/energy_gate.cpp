#include "echovault/energy_gate.hpp"
#include "echovault/vad_interface.hpp"

#include <algorithm>
#include <cmath>

namespace echovault {
namespace {

float rms_dbfs(double sum_squares, std::size_t samples) noexcept {
    if (samples == 0 || sum_squares == 0.0) {
        return -120.0f;
    }
    constexpr double kFullScaleSquared = 32768.0 * 32768.0;
    return static_cast<float>(
        10.0 * std::log10(sum_squares / (static_cast<double>(samples) * kFullScaleSquared)));
}

EnergyMetrics measure_frame(std::span<const int16_t> pcm, int sample_rate_hz, int channels,
                            float threshold_dbfs, ZcrBounds bounds) noexcept {
    EnergyMetrics result;
    const std::size_t samples_per_channel = pcm.size() / static_cast<std::size_t>(channels);
    if (samples_per_channel == 0) {
        return result;
    }

    for (int channel = 0; channel < channels; ++channel) {
        std::size_t zero_crossings = 0;
        double sum_squares = 0.0;
        bool previous_negative = pcm[channel] < 0;
        for (std::size_t i = 0; i < samples_per_channel; ++i) {
            const int sample = pcm[i * channels + channel];
            sum_squares += sample * sample;
            const bool negative = sample < 0;
            zero_crossings += negative != previous_negative;
            previous_negative = negative;
        }
        const float dbfs = rms_dbfs(sum_squares, samples_per_channel);
        const float zcr = samples_per_channel > 1
            ? static_cast<float>(zero_crossings) / static_cast<float>(samples_per_channel - 1)
            : 0.0f;
        const float crossings_per_second = zcr * static_cast<float>(sample_rate_hz);
        const bool valid_zcr = !bounds.enabled ||
            (crossings_per_second >= bounds.min_crossings_per_second &&
             crossings_per_second <= bounds.max_crossings_per_second);
        const bool candidate = dbfs >= threshold_dbfs && valid_zcr;
        // Both features must come from the same channel. Preserve the louder candidate.
        if ((candidate && !result.speech_candidate) ||
            (candidate == result.speech_candidate && dbfs > result.rms_dbfs)) {
            result.rms_dbfs = dbfs;
            result.zcr = zcr;
            result.speech_candidate = candidate;
        }
    }
    return result;
}

}  // namespace

void EnergyGate::configure(float threshold_dbfs, int frame_ms, int hangover_ms,
                           int sample_rate_hz, int channels, ZcrBounds bounds) noexcept {
    threshold_dbfs_ = threshold_dbfs;
    const int safe_frame_ms = std::max(frame_ms, 1);
    const int safe_hangover_ms = std::max(hangover_ms, 0);
    hangover_frames_ = safe_hangover_ms / safe_frame_ms + (safe_hangover_ms % safe_frame_ms != 0);
    sample_rate_hz_ = std::max(sample_rate_hz, 1);
    channels_ = channels == 2 ? 2 : 1;
    bounds_ = bounds;
    reset();
}

void EnergyGate::reset() noexcept {
    remaining_hangover_ = 0;
}

EnergyMetrics EnergyGate::evaluate(std::span<const int16_t> pcm_frame, bool voiced,
                                   bool apply_hangover) noexcept {
    auto metrics = measure_frame(pcm_frame, sample_rate_hz_, channels_, threshold_dbfs_, bounds_);
    metrics.speech_candidate &= voiced;
    if (!apply_hangover) {
        metrics.gate_open = metrics.speech_candidate;
        return metrics;
    }
    if (metrics.speech_candidate) {
        remaining_hangover_ = hangover_frames_;
        metrics.gate_open = true;
    } else if (remaining_hangover_ > 0) {
        --remaining_hangover_;
        metrics.gate_open = true;
    }
    return metrics;
}

bool EnergyVadFallback::is_speech(std::span<const int16_t> frame_pcm,
                                  int sample_rate_hz) noexcept {
    (void)sample_rate_hz;
    double sum_squares = 0.0;
    for (const int sample : frame_pcm) {
        sum_squares += sample * sample;
    }
    return rms_dbfs(sum_squares, frame_pcm.size()) >= speech_threshold_dbfs_;
}

bool EnergyZcrVad::is_speech(std::span<const int16_t> frame_pcm,
                             int sample_rate_hz) noexcept {
    return measure_frame(frame_pcm, sample_rate_hz, channels_, threshold_dbfs_, bounds_)
        .speech_candidate;
}

}  // namespace echovault
