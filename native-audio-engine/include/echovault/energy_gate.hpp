#pragma once

#include <cstdint>
#include <span>

namespace echovault {

struct EnergyMetrics {
    float rms_dbfs = -120.0f;
    float zcr = 0.0f;
    bool gate_open = false;
};

/**
 * L2 low-overhead energy + zero-crossing gate with hangover window.
 * Prevents waking deeper VAD/encoder stages during pure ambient silence.
 */
class EnergyGate final {
public:
    EnergyGate() noexcept = default;

    void configure(float threshold_dbfs, int frame_ms, int hangover_ms) noexcept;
    void reset() noexcept;

    [[nodiscard]] EnergyMetrics evaluate(std::span<const int16_t> pcm_frame) noexcept;

private:
    float threshold_dbfs_ = -42.0f;
    int hangover_frames_ = 60;
    int remaining_hangover_ = 0;
};

}  // namespace echovault
