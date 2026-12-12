#include "echovault/opus_encoder.hpp"

#include <algorithm>

#if ECHOVAULT_HAS_OPUS
#include <opus.h>
#endif

namespace echovault {
namespace {

#if ECHOVAULT_HAS_OPUS
class LibOpusEncoder final : public IOpusEncoder {
public:
    ~LibOpusEncoder() override {
        if (encoder_ != nullptr) {
            opus_encoder_destroy(encoder_);
            encoder_ = nullptr;
        }
    }

    bool init(int sample_rate_hz, int channels, int bitrate_bps) override {
        if (encoder_ != nullptr) {
            opus_encoder_destroy(encoder_);
            encoder_ = nullptr;
        }
        int err = OPUS_OK;
        encoder_ = opus_encoder_create(sample_rate_hz, channels, OPUS_APPLICATION_VOIP, &err);
        if (err != OPUS_OK || encoder_ == nullptr) {
            encoder_ = nullptr;
            return false;
        }
        channels_ = channels;
        opus_encoder_ctl(encoder_, OPUS_SET_VBR(1));
        opus_encoder_ctl(encoder_, OPUS_SET_DTX(1));
        opus_encoder_ctl(encoder_, OPUS_SET_COMPLEXITY(5));
        return set_bitrate(bitrate_bps);
    }

    int encode_frame(std::span<const int16_t> pcm_frame,
                     std::span<uint8_t> out_packet) noexcept override {
        if (encoder_ == nullptr || channels_ <= 0 || out_packet.empty()) {
            return -1;
        }
        const int frame_size = static_cast<int>(pcm_frame.size() / static_cast<std::size_t>(channels_));
        if (frame_size <= 0) {
            return -1;
        }
        return opus_encode(
            encoder_,
            pcm_frame.data(),
            frame_size,
            out_packet.data(),
            static_cast<opus_int32>(out_packet.size()));
    }

    void reset_history() noexcept override {
        if (encoder_) opus_encoder_ctl(encoder_, OPUS_RESET_STATE);
    }

    bool set_bitrate(int bitrate_bps) noexcept override {
        if (encoder_ == nullptr) {
            return false;
        }
        const int clamped = std::clamp(bitrate_bps, 6000, 128000);
        return opus_encoder_ctl(encoder_, OPUS_SET_BITRATE(clamped)) == OPUS_OK;
    }

    int lookahead_samples() const noexcept override {
        if (encoder_ == nullptr) {
            return 0;
        }
        opus_int32 lookahead = 0;
        if (opus_encoder_ctl(encoder_, OPUS_GET_LOOKAHEAD(&lookahead)) == OPUS_OK) {
            return static_cast<int>(lookahead);
        }
        return 0;
    }

    bool is_stub() const noexcept override { return false; }

private:
    OpusEncoder* encoder_ = nullptr;
    int channels_ = 1;
};
#endif

class StubOpusEncoder final : public IOpusEncoder {
public:
    bool init(int sample_rate_hz, int channels, int bitrate_bps) override {
        sample_rate_hz_ = sample_rate_hz;
        channels_ = std::max(channels, 1);
        bitrate_bps_ = bitrate_bps;
        initialized_ = true;
        return true;
    }

    int encode_frame(std::span<const int16_t> pcm_frame,
                     std::span<uint8_t> out_packet) noexcept override {
        if (!initialized_ || pcm_frame.empty() || out_packet.size() < 4) {
            return -1;
        }
        // Deterministic minimal placeholder header for offline skeleton verification.
        out_packet[0] = 0x45;  // 'E'
        out_packet[1] = 0x56;  // 'V'
        out_packet[2] = static_cast<uint8_t>(channels_);
        out_packet[3] = static_cast<uint8_t>((sample_rate_hz_ / 1000) & 0xFF);
        return 4;
    }

    bool set_bitrate(int bitrate_bps) noexcept override {
        bitrate_bps_ = bitrate_bps;
        return true;
    }

    int lookahead_samples() const noexcept override { return 0; }
    bool is_stub() const noexcept override { return true; }

private:
    int sample_rate_hz_ = 16000;
    int channels_ = 1;
    int bitrate_bps_ = 24000;
    bool initialized_ = false;
};

}  // namespace

std::unique_ptr<IOpusEncoder> create_opus_encoder() {
#if ECHOVAULT_HAS_OPUS
    return std::make_unique<LibOpusEncoder>();
#else
    return std::make_unique<StubOpusEncoder>();
#endif
}

}  // namespace echovault
