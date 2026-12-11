#pragma once

#include <cstdint>
#include <span>

namespace echovault {

/**
 * L3 Voice Activity Detector contract.
 * V1 uses EnergyVadFallback; V1-late/V2 plugs in Silero VAD behind this boundary.
 */
class IVadDetector {
public:
    virtual ~IVadDetector() = default;

    [[nodiscard]] virtual bool is_speech(std::span<const int16_t> frame_pcm,
                                         int sample_rate_hz) noexcept = 0;
    virtual void reset() noexcept = 0;
};

/**
 * Lightweight deterministic fallback VAD for V1 bootstrap without ONNX runtime dependencies.
 */
class EnergyVadFallback final : public IVadDetector {
public:
    explicit EnergyVadFallback(float speech_threshold_dbfs = -40.0f) noexcept
        : speech_threshold_dbfs_(speech_threshold_dbfs) {}

    [[nodiscard]] bool is_speech(std::span<const int16_t> frame_pcm,
                                 int sample_rate_hz) noexcept override;
    void reset() noexcept override {}

private:
    float speech_threshold_dbfs_;
};

}  // namespace echovault
