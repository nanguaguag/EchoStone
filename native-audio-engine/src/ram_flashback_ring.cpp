#include "echovault/ram_flashback_ring.hpp"

#include "echovault/ogg_opus_muxer.hpp"

#include <algorithm>
#include <array>
#include <cstdio>

namespace echovault {

void RamFlashbackRing::reserve(std::size_t max_bytes, std::size_t max_packets,
                                uint32_t max_duration_ms) {
    bytes_.assign(max_bytes, 0);
    packets_.resize(max_packets);
    max_duration_ms_ = max_duration_ms;
    clear();
}

void RamFlashbackRing::clear() noexcept {
    oldest_ = 0;
    count_ = 0;
    bytes_used_ = 0;
    write_pos_ = 0;
    duration_ms_ = 0;
}

bool RamFlashbackRing::push(std::span<const uint8_t> packet, uint32_t duration_ms) noexcept {
    if (packet.empty() || packet.size() > kMaxPacketBytes || packet.size() > bytes_.size() ||
        packets_.empty() || duration_ms == 0 || duration_ms > max_duration_ms_ || duration_ms > 120) {
        return false;
    }

    while (count_ == packets_.size() || packet.size() > bytes_.size() - bytes_used_ ||
           duration_ms > max_duration_ms_ - duration_ms_) {
        const auto& evicted = packets_[oldest_];
        duration_ms_ -= evicted.duration_ms;
        bytes_used_ -= evicted.size;
        oldest_ = (oldest_ + 1) % packets_.size();
        --count_;
    }

    const auto first = std::min(packet.size(), bytes_.size() - write_pos_);
    std::copy_n(packet.data(), first, bytes_.data() + write_pos_);
    std::copy(packet.begin() + static_cast<std::ptrdiff_t>(first), packet.end(), bytes_.begin());
    packets_[(oldest_ + count_) % packets_.size()] = {write_pos_, packet.size(), duration_ms};
    write_pos_ = (write_pos_ + packet.size()) % bytes_.size();
    bytes_used_ += packet.size();
    duration_ms_ += duration_ms;
    ++count_;
    return true;
}

bool RamFlashbackRing::freeze_to_ogg_opus(const std::string& output_path, int sample_rate_hz,
                                         int channels, uint16_t pre_skip_48k) const {
    if (count_ == 0) {
        return false;
    }
    OggOpusMuxer muxer;
    if (!muxer.open(output_path, sample_rate_hz, channels, pre_skip_48k)) {
        return false;
    }

    std::array<uint8_t, kMaxPacketBytes> scratch{};
    bool ok = true;
    for (std::size_t i = 0; i < count_ && ok; ++i) {
        const auto& packet = packets_[(oldest_ + i) % packets_.size()];
        const auto first = std::min(packet.size, bytes_.size() - packet.start);
        std::copy_n(bytes_.data() + packet.start, first, scratch.data());
        std::copy_n(bytes_.data(), packet.size - first, scratch.data() + first);
        ok = muxer.write_audio_packet(std::span(scratch).first(packet.size), packet.duration_ms * 48);
    }
    const bool closed = muxer.close();
    if (!ok || !closed) {
        std::remove(output_path.c_str());
        return false;
    }
    return true;
}

}  // namespace echovault
