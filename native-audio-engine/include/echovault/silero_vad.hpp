#pragma once

#include "echovault/vad_interface.hpp"
#include <array>
#include <vector>

namespace echovault {

// Specialized 16 kHz graph. The owner verifies the entire ONNX digest before installation.
class SileroVadDetector final : public IVadDetector {
public:
    static constexpr std::size_t model_size = 2204103;
    explicit SileroVadDetector(std::span<const uint8_t> model);
    bool is_speech(std::span<const int16_t> pcm, int sample_rate_hz) noexcept override;
    void reset() noexcept override;
    static bool threshold(float probability, bool active) noexcept {
        return probability >= (active ? 0.35f : 0.5f);
    }
    [[nodiscard]] float probability() const noexcept { return probability_; }

private:
    float infer() noexcept;
    std::array<std::vector<float>, 15> weights_;
    std::array<float, 640> window_{};
    std::array<float, 128> hidden_{}, cell_{};
    std::size_t filled_ = 0;
    float probability_ = 0;
    bool active_ = false;
};

}  // namespace echovault
