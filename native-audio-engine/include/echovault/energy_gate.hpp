#pragma once

#include <cstdint>
#include <span>

namespace echovault {

struct EnergyMetrics {
    float rms_dbfs = -120.0f;
    float zcr = 0.0f;
    bool gate_open = false;
    bool speech_candidate = false;
};

struct ZcrBounds {
    bool enabled = true;
    float min_crossings_per_second = 125.0f;
    float max_crossings_per_second = 9000.0f;
};

/**
 * L2 low-overhead energy + zero-crossing gate with hangover window.
 * Prevents waking deeper VAD/encoder stages during pure ambient silence.
 */
class EnergyGate final {
public:
    EnergyGate() noexcept = default;

    void configure(float threshold_dbfs, int frame_ms, int hangover_ms,
                   int sample_rate_hz = 16000, int channels = 1, ZcrBounds bounds = {}) noexcept;
    void set_threshold_dbfs(float threshold_dbfs) noexcept { threshold_dbfs_ = threshold_dbfs; }
    void reset() noexcept;

    [[nodiscard]] EnergyMetrics evaluate(std::span<const int16_t> pcm_frame, bool voiced = true,
                                         bool apply_hangover = true) noexcept;
    void trigger_hangover() noexcept { remaining_hangover_ = hangover_frames_; }
    bool tick_hangover() noexcept {
        if (remaining_hangover_ <= 0) return false;
        --remaining_hangover_;
        return true;
    }

private:
    float threshold_dbfs_ = -42.0f;
    int sample_rate_hz_ = 16000;
    int channels_ = 1;
    ZcrBounds bounds_{};
    int hangover_frames_ = 60;
    int remaining_hangover_ = 0;
};

}  // namespace echovault
