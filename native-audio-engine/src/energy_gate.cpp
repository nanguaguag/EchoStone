#include "echovault/energy_gate.hpp"
#include "echovault/vad_interface.hpp"

#include <algorithm>
#include <cmath>

namespace echovault {
namespace {

float compute_rms_dbfs(std::span<const int16_t> pcm_frame) noexcept {
    if (pcm_frame.empty()) {
        return -120.0f;
    }
    double sum_sq = 0.0;
    for (int16_t sample : pcm_frame) {
        const double normalized = static_cast<double>(sample) / 32768.0;
        sum_sq += normalized * normalized;
    }
    const double rms = std::sqrt(sum_sq / static_cast<double>(pcm_frame.size()));
    if (rms <= 1e-6) {
        return -120.0f;
    }
    return static_cast<float>(20.0 * std::log10(rms));
}

}  // namespace

void EnergyGate::configure(float threshold_dbfs, int frame_ms, int hangover_ms) noexcept {
    threshold_dbfs_ = threshold_dbfs;
    const int safe_frame_ms = std::max(frame_ms, 1);
    hangover_frames_ = std::max(hangover_ms / safe_frame_ms, 0);
    reset();
}

void EnergyGate::reset() noexcept {
    remaining_hangover_ = 0;
}

EnergyMetrics EnergyGate::evaluate(std::span<const int16_t> pcm_frame) noexcept {
    EnergyMetrics metrics{};
    if (pcm_frame.empty()) {
        metrics.gate_open = (remaining_hangover_ > 0);
        if (remaining_hangover_ > 0) {
            --remaining_hangover_;
        }
        return metrics;
    }

    metrics.rms_dbfs = compute_rms_dbfs(pcm_frame);

    std::size_t zero_crossings = 0;
    for (std::size_t i = 1; i < pcm_frame.size(); ++i) {
        if ((pcm_frame[i - 1] >= 0 && pcm_frame[i] < 0) ||
            (pcm_frame[i - 1] < 0 && pcm_frame[i] >= 0)) {
            ++zero_crossings;
        }
    }
    if (pcm_frame.size() > 1) {
        metrics.zcr = static_cast<float>(zero_crossings) /
                      static_cast<float>(pcm_frame.size() - 1);
    }

    if (metrics.rms_dbfs >= threshold_dbfs_) {
        remaining_hangover_ = hangover_frames_;
        metrics.gate_open = true;
    } else if (remaining_hangover_ > 0) {
        --remaining_hangover_;
        metrics.gate_open = true;
    } else {
        metrics.gate_open = false;
    }

    return metrics;
}

bool EnergyVadFallback::is_speech(std::span<const int16_t> frame_pcm,
                                  int sample_rate_hz) noexcept {
    (void)sample_rate_hz;
    return compute_rms_dbfs(frame_pcm) >= speech_threshold_dbfs_;
}

}  // namespace echovault
