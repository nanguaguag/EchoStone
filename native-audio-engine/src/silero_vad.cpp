#include "echovault/silero_vad.hpp"

#include <algorithm>
#include <bit>
#include <cmath>
#include <cstring>
#include <stdexcept>

namespace echovault {
namespace {
float dot(const float* a, const float* b, int n) noexcept {
    float sum = 0;
    for (int i = 0; i < n; ++i) sum += a[i] * b[i];
    return sum;
}

float sigmoid(float x) noexcept { return 1.0f / (1.0f + std::exp(-x)); }

// Channel-major Conv1d with kernel 3 and one sample of zero padding.
void conv(const float* x, float* y, int inputs, int outputs, int width, int stride,
          const float* weights, const float* bias) noexcept {
    for (int o = 0; o < outputs; ++o) {
        for (int t = 0; t < width; t += stride) {
            float sum = bias[o];
            for (int i = 0; i < inputs; ++i) {
                const float* w = weights + 3 * (o * inputs + i);
                const float* v = x + i * width + t;
                if (t > 0) sum += w[0] * v[-1];
                sum += w[1] * v[0];
                if (t + 1 < width) sum += w[2] * v[1];
            }
            *y++ = std::max(0.0f, sum);
        }
    }
}
}  // namespace

SileroVadDetector::SileroVadDetector(std::span<const uint8_t> model) {
    static_assert(std::endian::native == std::endian::little && sizeof(float) == 4);
    if (model.size() != model_size) throw std::invalid_argument("Unsupported Silero model");
    // TensorProto.raw_data offsets for the pinned graph, in execution order.
    struct Tensor { std::size_t offset, count; };
    constexpr Tensor tensors[] = {
        {964738, 258 * 256}, // STFT basis
        {1228983, 128 * 129 * 3}, {1427171, 128},
        {1427735, 64 * 128 * 3}, {1526082, 64},
        {1526389, 64 * 64 * 3}, {1575584, 64},
        {1575892, 128 * 64 * 3}, {1674240, 128},
        {1674795, 512 * 128}, {1936982, 512 * 128}, {2199162, 512}, {2201246, 512},
        {2203339, 128}, {2203887, 1}
    };
    for (std::size_t i = 0; i < weights_.size(); ++i) {
        const auto [offset, count] = tensors[i];
        weights_[i].resize(count);
        std::memcpy(weights_[i].data(), model.data() + offset, count * sizeof(float));
    }
}

float SileroVadDetector::infer() noexcept {
    // 64 context + 512 new samples + 64 reflected samples.
    for (int i = 0; i < 64; ++i) window_[576 + i] = window_[574 - i];
    const auto& w = weights_;
    float a[129 * 4], b[128 * 4];
    for (int f = 0; f < 129; ++f) {
        for (int t = 0; t < 4; ++t) {
            const auto* x = window_.data() + t * 128;
            const float re = dot(x, w[0].data() + f * 256, 256);
            const float im = dot(x, w[0].data() + (129 + f) * 256, 256);
            a[f * 4 + t] = std::sqrt(re * re + im * im);
        }
    }
    conv(a, b, 129, 128, 4, 1, w[1].data(), w[2].data());
    conv(b, a, 128, 64, 4, 2, w[3].data(), w[4].data());
    conv(a, b, 64, 64, 2, 2, w[5].data(), w[6].data());
    conv(b, a, 64, 128, 1, 1, w[7].data(), w[8].data());
    for (int i = 0; i < 512; ++i) {
        b[i] = dot(a, w[9].data() + i * 128, 128) + w[11][i] +
               dot(hidden_.data(), w[10].data() + i * 128, 128) + w[12][i];
    }
    float logit = w[14][0];
    for (int i = 0; i < 128; ++i) {
        cell_[i] = sigmoid(b[128 + i]) * cell_[i] + sigmoid(b[i]) * std::tanh(b[256 + i]);
        hidden_[i] = sigmoid(b[384 + i]) * std::tanh(cell_[i]);
        logit += w[13][i] * std::max(0.0f, hidden_[i]);
    }
    return sigmoid(logit);
}

bool SileroVadDetector::is_speech(std::span<const int16_t> pcm, int rate) noexcept {
    if (rate != 16000) return true; // Defer to the pipeline's L2 gate.
    for (const auto sample : pcm) {
        window_[64 + filled_++] = sample / 32768.0f;
        if (filled_ == 512) {
            probability_ = infer();
            active_ = threshold(probability_, active_);
            std::copy_n(window_.begin() + 512, 64, window_.begin());
            filled_ = 0;
        }
    }
    return active_;
}

void SileroVadDetector::reset() noexcept {
    window_.fill(0);
    hidden_.fill(0);
    cell_.fill(0);
    filled_ = 0;
    active_ = false;
    probability_ = 0;
}
}  // namespace echovault
