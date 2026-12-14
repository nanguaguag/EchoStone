#include "echovault/ogg_opus_muxer.hpp"

#include <algorithm>
#include <array>
#include <cstdio>
#include <cstring>

namespace echovault {
namespace {

constexpr std::array<uint32_t, 256> build_ogg_crc_table() noexcept {
    std::array<uint32_t, 256> table{};
    for (uint32_t i = 0; i < 256; ++i) {
        uint32_t crc = i << 24U;
        for (int bit = 0; bit < 8; ++bit) {
            crc = (crc & 0x80000000U) ? ((crc << 1U) ^ 0x04C11DB7U) : (crc << 1U);
        }
        table[i] = crc;
    }
    return table;
}

constexpr auto kOggCrcTable = build_ogg_crc_table();

void write_le16(uint8_t* dst, uint16_t value) noexcept {
    dst[0] = static_cast<uint8_t>(value & 0xFFU);
    dst[1] = static_cast<uint8_t>((value >> 8U) & 0xFFU);
}

void write_le32(uint8_t* dst, uint32_t value) noexcept {
    dst[0] = static_cast<uint8_t>(value & 0xFFU);
    dst[1] = static_cast<uint8_t>((value >> 8U) & 0xFFU);
    dst[2] = static_cast<uint8_t>((value >> 16U) & 0xFFU);
    dst[3] = static_cast<uint8_t>((value >> 24U) & 0xFFU);
}

void write_le64(uint8_t* dst, uint64_t value) noexcept {
    for (int i = 0; i < 8; ++i) {
        dst[i] = static_cast<uint8_t>((value >> (i * 8)) & 0xFFULL);
    }
}

}  // namespace

OggOpusMuxer::OggOpusMuxer() {
    lacing_table_.reserve(kMaxPageLacing);
    payload_buffer_.reserve(65536);
    page_buffer_.reserve(65536 + kHeaderSize + kMaxPageLacing);
}

OggOpusMuxer::~OggOpusMuxer() {
    close();
}

uint32_t OggOpusMuxer::compute_ogg_crc32(std::span<const uint8_t> page_bytes) noexcept {
    uint32_t crc = 0;
    for (uint8_t b : page_bytes) {
        crc = (crc << 8U) ^ kOggCrcTable[((crc >> 24U) & 0xFFU) ^ b];
    }
    return crc;
}

bool OggOpusMuxer::open(const std::string& file_path,
                        int input_sample_rate_hz,
                        int channels,
                        uint16_t pre_skip_48k,
                        uint32_t serial_number) {
    close();
    if (file_path.empty() || (channels != 1 && channels != 2) || input_sample_rate_hz <= 0) {
        return false;
    }

    if (!file_.open(file_path.c_str())) {
        return false;
    }

    if (begin(input_sample_rate_hz, channels, pre_skip_48k, serial_number)) return true;
    file_.close();
    std::remove(file_path.c_str());
    return false;
}

bool OggOpusMuxer::open_memory(std::span<uint8_t> output, uint16_t skip) {
    close();
    memory_ = output;
    if (!output.empty() && begin(16000, 1, skip, 0x45563031U)) return true;
    memory_ = {};
    return false;
}

bool OggOpusMuxer::begin(int input_sample_rate_hz, int channels, uint16_t pre_skip_48k, uint32_t serial_number) {
    serial_number_ = serial_number;
    page_sequence_ = 0;
    granule_pos_48k_ = 0;
    bytes_written_ = 0;
    packets_in_page_ = 0;
    failed_ = false;
    lacing_table_.clear();
    payload_buffer_.clear();

    return write_opus_head(input_sample_rate_hz, channels, pre_skip_48k) && write_opus_tags();
}

bool OggOpusMuxer::write_opus_head(int input_sample_rate_hz,
                                   int channels,
                                   uint16_t pre_skip_48k) noexcept {
    std::array<uint8_t, 19> head{};
    std::memcpy(head.data(), "OpusHead", 8);
    head[8] = 1;  // RFC 7845 version
    head[9] = static_cast<uint8_t>(channels);
    write_le16(head.data() + 10, pre_skip_48k);
    write_le32(head.data() + 12, static_cast<uint32_t>(input_sample_rate_hz));
    write_le16(head.data() + 16, 0);  // Output gain 0 dB
    head[18] = 0;                     // Channel mapping family 0 (mono/stereo)

    return write_single_packet_page(head, 0ULL, /*is_bos=*/true, /*is_eos=*/false);
}

bool OggOpusMuxer::write_opus_tags() noexcept {
    static constexpr const char kVendor[] = "EchoVault libopus";
    constexpr uint32_t kVendorLen = sizeof(kVendor) - 1;

    std::array<uint8_t, 8 + 4 + kVendorLen + 4> tags{};
    std::memcpy(tags.data(), "OpusTags", 8);
    write_le32(tags.data() + 8, kVendorLen);
    std::memcpy(tags.data() + 12, kVendor, kVendorLen);
    write_le32(tags.data() + 12 + kVendorLen, 0U);  // 0 user comments in V1

    return write_single_packet_page(tags, 0ULL, /*is_bos=*/false, /*is_eos=*/false);
}

bool OggOpusMuxer::write_single_packet_page(std::span<const uint8_t> packet,
                                            uint64_t granule_pos,
                                            bool is_bos,
                                            bool is_eos) noexcept {
    lacing_table_.clear();
    payload_buffer_.clear();

    std::size_t rem = packet.size();
    while (rem >= 255) {
        lacing_table_.push_back(255);
        rem -= 255;
    }
    lacing_table_.push_back(static_cast<uint8_t>(rem));

    payload_buffer_.insert(payload_buffer_.end(), packet.begin(), packet.end());
    const uint64_t saved_granule = granule_pos_48k_;
    granule_pos_48k_ = granule_pos;
    const bool ok = flush_current_page(is_bos, is_eos);
    granule_pos_48k_ = saved_granule;
    return ok;
}

bool OggOpusMuxer::write_audio_packet(std::span<const uint8_t> opus_packet,
                                      uint32_t granule_increment_48k) noexcept {
    if (!is_open() || failed_ || opus_packet.empty()) {
        return false;
    }

    const std::size_t lacing_needed = (opus_packet.size() / 255U) + 1U;
    if (lacing_needed > kMaxPageLacing) {
        return false;
    }

    if (packets_in_page_ >= kPacketsPerPageTarget ||
        (lacing_table_.size() + lacing_needed > kMaxPageLacing) ||
        (payload_buffer_.size() + opus_packet.size() > 65536U)) {
        if (!flush_current_page(/*is_bos=*/false, /*is_eos=*/false)) {
            return false;
        }
    }

    std::size_t rem = opus_packet.size();
    while (rem >= 255U) {
        lacing_table_.push_back(255);
        rem -= 255U;
    }
    lacing_table_.push_back(static_cast<uint8_t>(rem));

    payload_buffer_.insert(payload_buffer_.end(), opus_packet.begin(), opus_packet.end());
    granule_pos_48k_ += granule_increment_48k;
    ++packets_in_page_;

    return true;
}

bool OggOpusMuxer::flush_current_page(bool is_bos, bool is_eos) noexcept {
    if (!is_open()) {
        return false;
    }

    const std::size_t seg_count = lacing_table_.size();
    const std::size_t total_size = kHeaderSize + seg_count + payload_buffer_.size();
    page_buffer_.resize(total_size);

    uint8_t* hdr = page_buffer_.data();
    std::memcpy(hdr, "OggS", 4);
    hdr[4] = 0x00;  // stream_structure_version
    uint8_t flags = 0x00;
    if (is_bos) flags |= 0x02;
    if (is_eos) flags |= 0x04;
    hdr[5] = flags;

    write_le64(hdr + 6, granule_pos_48k_);
    write_le32(hdr + 14, serial_number_);
    write_le32(hdr + 18, page_sequence_++);
    write_le32(hdr + 22, 0U);  // Zero CRC field before calculation
    hdr[26] = static_cast<uint8_t>(seg_count);

    if (seg_count > 0) {
        std::memcpy(hdr + kHeaderSize, lacing_table_.data(), seg_count);
    }
    if (!payload_buffer_.empty()) {
        std::memcpy(hdr + kHeaderSize + seg_count, payload_buffer_.data(), payload_buffer_.size());
    }

    const uint32_t crc = compute_ogg_crc32(page_buffer_);
    write_le32(hdr + 22, crc);

    bool written;
    if (!memory_.empty()) {
        written = page_buffer_.size() <= memory_.size() - bytes_written_;
        if (written) std::copy(page_buffer_.begin(), page_buffer_.end(), memory_.data() + bytes_written_);
    } else {
        written = file_.write(page_buffer_);
    }
    lacing_table_.clear();
    payload_buffer_.clear();
    packets_in_page_ = 0;

    if (!written) {
        failed_ = true;
        return false;
    }
    bytes_written_ += static_cast<uint64_t>(total_size);
    return true;
}

bool OggOpusMuxer::abort_and_wipe() noexcept {
    for (auto* buffer : {&payload_buffer_, &page_buffer_}) {
        buffer->resize(buffer->capacity());
        for (volatile auto& value : *buffer) value = 0;
        buffer->clear();
    }
    lacing_table_.clear();
    packets_in_page_ = 0;
    bytes_written_ = 0;
    granule_pos_48k_ = 0;
    page_sequence_ = 0;
    failed_ = false;
    for (volatile uint8_t& value : memory_) value = 0;
    memory_ = {};
    const bool wiped = !file_.is_open() || file_.overwrite();
    return file_.close() && wiped;
}

bool OggOpusMuxer::close() noexcept {
    if (!is_open()) {
        return !failed_;
    }
    // Never emit a bogus EOS page after a write failure or memory overflow.
    const bool ok = !failed_ && flush_current_page(/*is_bos=*/false, /*is_eos=*/true);
    memory_ = {};
    const bool closed = file_.close();
    const bool had_failure = failed_;
    failed_ = false;
    return !had_failure && ok && closed;
}

}  // namespace echovault
