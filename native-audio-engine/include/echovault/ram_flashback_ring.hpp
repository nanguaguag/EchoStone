#pragma once

#include <cstddef>
#include <cstdint>
#include <span>
#include <string>
#include <vector>

namespace echovault {

/** Single-owner circular Opus history. All storage is acquired in reserve(). */
class RamFlashbackRing final {
public:
    static constexpr std::size_t kDefaultBytes = 11 * 1024 * 1024 / 2;
    static constexpr uint32_t kDefaultDurationMs = 30 * 60 * 1000;
    static constexpr std::size_t kMaxPacketBytes = 4000;

    void reserve(std::size_t max_bytes, std::size_t max_packets, uint32_t max_duration_ms);
    void clear() noexcept;
    void shred() noexcept {
        for (volatile auto& value : bytes_) value = 0;
        for (auto& packet : packets_) {
            volatile std::size_t* s = &packet.start;
            volatile std::size_t* l = &packet.size;
            volatile uint32_t* d = &packet.duration_ms;
            *s = 0;
            *l = 0;
            *d = 0;
        }
        clear();
    }
    bool push(std::span<const uint8_t> packet, uint32_t duration_ms) noexcept;

    bool freeze_to_ogg_opus(const std::string& output_path, int sample_rate_hz, int channels,
                            uint16_t pre_skip_48k) const;

    [[nodiscard]] std::size_t packet_count() const noexcept { return count_; }
    [[nodiscard]] uint32_t duration_ms() const noexcept { return duration_ms_; }

private:
    struct Packet {
        std::size_t start;
        std::size_t size;
        uint32_t duration_ms;
    };

    std::vector<uint8_t> bytes_;
    std::vector<Packet> packets_;
    std::size_t oldest_ = 0;
    std::size_t count_ = 0;
    std::size_t bytes_used_ = 0;
    std::size_t write_pos_ = 0;
    uint32_t duration_ms_ = 0;
    uint32_t max_duration_ms_ = 0;
};

}  // namespace echovault
