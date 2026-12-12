#pragma once

#include <cstdint>
#include <memory>
#include <span>

namespace echovault {

/**
 * Codec abstraction decoupling pipeline logic from static libopus or offline stub encoder.
 */
class IOpusEncoder {
public:
    virtual ~IOpusEncoder() = default;

    virtual bool init(int sample_rate_hz, int channels, int bitrate_bps) = 0;

    /**
     * Encodes one 20ms PCM frame into out_packet.
     * @return Encoded byte size (>= 0), or negative error code on failure.
     */
    virtual int encode_frame(std::span<const int16_t> pcm_frame,
                             std::span<uint8_t> out_packet) noexcept = 0;

    virtual void reset_history() noexcept {}
    virtual bool set_bitrate(int bitrate_bps) noexcept = 0;
    [[nodiscard]] virtual int lookahead_samples() const noexcept = 0;
    [[nodiscard]] virtual bool is_stub() const noexcept = 0;
};

[[nodiscard]] std::unique_ptr<IOpusEncoder> create_opus_encoder();

}  // namespace echovault
