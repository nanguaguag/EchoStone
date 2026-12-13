#pragma once

#include <cstdint>
#include <span>

struct Fvad;

namespace echovault {

class WebRtcVad final {
public:
    WebRtcVad() = default;
    WebRtcVad(const WebRtcVad&) = delete;
    WebRtcVad& operator=(const WebRtcVad&) = delete;
    ~WebRtcVad();
    bool init(bool enabled) noexcept;
    void reset() noexcept;
    bool accepts(std::span<const int16_t> frame) noexcept;
private:
    Fvad* state_ = nullptr;
};

class SoftAgc final {
public:
    void reset() noexcept { gain_ = 1.0f; }
    void process(std::span<int16_t> frame) noexcept;
private:
    float gain_ = 1.0f;
};

}  // namespace echovault
