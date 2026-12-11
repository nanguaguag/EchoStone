#include "echovault/biquad_hpf.hpp"

#include <algorithm>
#include <cmath>
#include <numbers>

namespace echovault {

void BiquadHpf::configure(int sample_rate_hz, float cutoff_hz) noexcept {
    sample_rate_hz_ = std::max(sample_rate_hz, 8000);
    const float max_cutoff = static_cast<float>(sample_rate_hz_) * 0.45f;
    cutoff_hz_ = std::clamp(std::isfinite(cutoff_hz) ? cutoff_hz : 120.0f, 10.0f, max_cutoff);

    constexpr float kButterworthQ = 0.70710678f;
    const float omega = 2.0f * std::numbers::pi_v<float> * cutoff_hz_ /
                        static_cast<float>(sample_rate_hz_);
    const float cos_w = std::cos(omega);
    const float sin_w = std::sin(omega);
    const float alpha = sin_w / (2.0f * kButterworthQ);

    const float a0 = 1.0f + alpha;
    b0_ = ((1.0f + cos_w) * 0.5f) / a0;
    b1_ = (-(1.0f + cos_w)) / a0;
    b2_ = ((1.0f + cos_w) * 0.5f) / a0;
    a1_ = (-2.0f * cos_w) / a0;
    a2_ = (1.0f - alpha) / a0;

    reset();
}

void BiquadHpf::reset() noexcept {
    for (int ch = 0; ch < kMaxChannels; ++ch) {
        z1_[ch] = 0.0f;
        z2_[ch] = 0.0f;
    }
}

float BiquadHpf::process_sample(float x) noexcept {
    return process_channel(x, 0);
}

float BiquadHpf::process_channel(float x, int channel) noexcept {
    const float y = b0_ * x + z1_[channel];
    z1_[channel] = b1_ * x - a1_ * y + z2_[channel];
    z2_[channel] = b2_ * x - a2_ * y;
    return y;
}

void BiquadHpf::process_in_place(std::span<int16_t> samples, int channels) noexcept {
    const int ch_count = (channels == 2) ? 2 : 1;
    const std::size_t total = samples.size();

    for (std::size_t i = 0; i < total; ++i) {
        const int ch = (ch_count == 2) ? static_cast<int>(i & 1U) : 0;
        const float y = process_channel(static_cast<float>(samples[i]), ch);
        const float clamped = std::clamp(y, -32768.0f, 32767.0f);
        samples[i] = static_cast<int16_t>(std::lround(clamped));
    }
}

}  // namespace echovault
