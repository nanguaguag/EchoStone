#include "echovault/soft_agc.hpp"

#include <algorithm>
#include <cmath>
#if ECHOVAULT_ENABLE_FVAD
#include <fvad.h>
#endif

namespace echovault {

WebRtcVad::~WebRtcVad() {
#if ECHOVAULT_ENABLE_FVAD
    if (state_) fvad_free(state_);
#endif
}

bool WebRtcVad::init(bool enabled) noexcept {
#if ECHOVAULT_ENABLE_FVAD
    if (state_) fvad_free(state_);
    state_ = enabled ? fvad_new() : nullptr;
    if (enabled && !state_) return false;
    reset();
#else
    (void)enabled;
#endif
    return true;
}

void WebRtcVad::reset() noexcept {
#if ECHOVAULT_ENABLE_FVAD
    if (!state_) return;
    fvad_reset(state_);
    fvad_set_mode(state_, 2);
    fvad_set_sample_rate(state_, 16000);
#endif
}

bool WebRtcVad::accepts(std::span<const int16_t> frame) noexcept {
#if ECHOVAULT_ENABLE_FVAD
    if (state_) return frame.size() == 320 && fvad_process(state_, frame.data(), frame.size()) == 1;
#else
    (void)frame;
    (void)state_;
#endif
    return true;
}

void SoftAgc::process(std::span<int16_t> frame) noexcept {
    if (frame.empty()) return;
    // Look ahead over the buffered frame. Target -18 dBFS, cap at +16 dB.
    constexpr float target = 4125.25f;
    constexpr float maximum = 6.309573f;
    double energy = 0;
    for (const auto x : frame) energy += static_cast<double>(x) * x;
    const float rms = static_cast<float>(std::sqrt(energy / frame.size()));
    const float desired = rms < 16.0f ? 1.0f : std::min(maximum, target / rms);
    const float next = gain_ + (desired - gain_) * (desired < gain_ ? 0.85f : 0.12f);
    const float step = (next - gain_) / frame.size();
    for (auto& sample : frame) {
        gain_ += step;
        float y = gain_ * sample;
        if (std::abs(y) > 26000.0f) {
            const float excess = std::abs(y) - 26000.0f;
            y = std::copysign(26000.0f + 6700.0f * excess / (6700.0f + excess), y);
        }
        sample = static_cast<int16_t>(std::round(y));
    }
    gain_ = next;
}

}  // namespace echovault
