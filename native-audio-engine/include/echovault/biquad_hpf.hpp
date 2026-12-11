#pragma once

#include <cstdint>
#include <span>

namespace echovault {

/**
 * Second-order Butterworth biquad high-pass filter used as the L1 acoustic funnel
 * to attenuate pocket-fabric friction and wind rumble below cutoff_hz (~120 Hz).
 */
class BiquadHpf final {
public:
    BiquadHpf() noexcept { configure(sample_rate_hz_); }

    void configure(int sample_rate_hz, float cutoff_hz = 120.0f) noexcept;
    void set_cutoff(float cutoff_hz) noexcept { configure(sample_rate_hz_, cutoff_hz); }
    void reset() noexcept;

    [[nodiscard]] float process_sample(float x) noexcept;
    void process_in_place(std::span<int16_t> samples, int channels = 1) noexcept;

    [[nodiscard]] float cutoff_hz() const noexcept { return cutoff_hz_; }
    [[nodiscard]] int sample_rate_hz() const noexcept { return sample_rate_hz_; }

private:
    [[nodiscard]] float process_channel(float sample, int channel) noexcept;

    static constexpr int kMaxChannels = 2;

    int sample_rate_hz_ = 16000;
    float cutoff_hz_ = 120.0f;

    float b0_ = 1.0f;
    float b1_ = 0.0f;
    float b2_ = 0.0f;
    float a1_ = 0.0f;
    float a2_ = 0.0f;

    float z1_[kMaxChannels]{0.0f, 0.0f};
    float z2_[kMaxChannels]{0.0f, 0.0f};
};

}  // namespace echovault
