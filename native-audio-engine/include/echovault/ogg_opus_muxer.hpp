#pragma once

#include "echovault/segment_file.hpp"

#include <cstdint>
#include <span>
#include <string>
#include <vector>

namespace echovault {

/**
 * RFC 7845 / RFC 3533 compliant OggOpus (.opus) stream muxer.
 * Pre-allocates page assembly storage during construction/open to avoid
 * heap allocations while writing audio packets.
 */
class OggOpusMuxer final {
public:
    OggOpusMuxer();
    ~OggOpusMuxer();

    OggOpusMuxer(const OggOpusMuxer&) = delete;
    OggOpusMuxer& operator=(const OggOpusMuxer&) = delete;

    bool open(const std::string& file_path,
              int input_sample_rate_hz,
              int channels,
              uint16_t pre_skip_48k,
              uint32_t serial_number = 0x45563031U);

    bool open_memory(std::span<uint8_t> output, uint16_t pre_skip_48k);

    bool write_audio_packet(std::span<const uint8_t> opus_packet,
                            uint32_t granule_increment_48k) noexcept;

    bool abort_and_wipe() noexcept;
    bool close() noexcept;

    [[nodiscard]] bool is_open() const noexcept { return !memory_.empty() || file_.is_open(); }
    [[nodiscard]] uint64_t bytes_written() const noexcept { return bytes_written_; }
    [[nodiscard]] uint64_t granule_position_48k() const noexcept { return granule_pos_48k_; }

    /**
     * Computes RFC 3533 Ogg CRC-32 (polynomial 0x04C11DB7, unreflected, init 0).
     */
    [[nodiscard]] static uint32_t compute_ogg_crc32(std::span<const uint8_t> page_bytes) noexcept;

private:
    static constexpr std::size_t kMaxPageLacing = 255;
    static constexpr std::size_t kPacketsPerPageTarget = 25;  // ~500ms at 20ms frames
    static constexpr std::size_t kHeaderSize = 27;

    bool write_opus_head(int input_sample_rate_hz, int channels, uint16_t pre_skip_48k) noexcept;
    bool write_opus_tags() noexcept;
    bool flush_current_page(bool is_bos, bool is_eos) noexcept;
    bool write_single_packet_page(std::span<const uint8_t> packet,
                                  uint64_t granule_pos,
                                  bool is_bos,
                                  bool is_eos) noexcept;

    bool begin(int rate, int channels, uint16_t skip, uint32_t serial);
    std::span<uint8_t> memory_;
    SegmentFile file_;
    uint32_t serial_number_ = 0x45563031U;
    uint32_t page_sequence_ = 0;
    uint64_t granule_pos_48k_ = 0;
    uint64_t bytes_written_ = 0;

    std::vector<uint8_t> lacing_table_;
    std::vector<uint8_t> payload_buffer_;
    std::vector<uint8_t> page_buffer_;
    std::size_t packets_in_page_ = 0;
    bool failed_ = false;
};

}  // namespace echovault
