#include "echovault/ring_buffer.hpp"

#include <algorithm>

namespace echovault {

PcmRingBuffer::PcmRingBuffer(std::size_t capacity_samples) {
    reserve(capacity_samples);
}

void PcmRingBuffer::reserve(std::size_t capacity_samples) {
    storage_.assign(capacity_samples, 0);
    write_pos_ = 0;
    count_ = 0;
}

void PcmRingBuffer::clear() noexcept {
    write_pos_ = 0;
    count_ = 0;
}

void PcmRingBuffer::push(std::span<const int16_t> samples) noexcept {
    const std::size_t cap = storage_.size();
    if (cap == 0 || samples.empty()) {
        return;
    }

    if (samples.size() >= cap) {
        const auto tail = samples.subspan(samples.size() - cap);
        std::copy(tail.begin(), tail.end(), storage_.begin());
        write_pos_ = 0;
        count_ = cap;
        return;
    }

    const std::size_t first_part = std::min(samples.size(), cap - write_pos_);
    std::copy_n(samples.data(), first_part, storage_.data() + write_pos_);

    const std::size_t remaining = samples.size() - first_part;
    if (remaining > 0) {
        std::copy_n(samples.data() + first_part, remaining, storage_.data());
    }

    write_pos_ = (write_pos_ + samples.size()) % cap;
    count_ = std::min(cap, count_ + samples.size());
}

std::size_t PcmRingBuffer::read_chronological(std::span<int16_t> dst) const noexcept {
    const std::size_t cap = storage_.size();
    if (cap == 0 || count_ == 0 || dst.empty()) {
        return 0;
    }

    const std::size_t to_copy = std::min(count_, dst.size());
    const std::size_t start_pos = (write_pos_ + cap - count_) % cap;
    const std::size_t first_part = std::min(to_copy, cap - start_pos);

    std::copy_n(storage_.data() + start_pos, first_part, dst.data());
    const std::size_t remaining = to_copy - first_part;
    if (remaining > 0) {
        std::copy_n(storage_.data(), remaining, dst.data() + first_part);
    }
    return to_copy;
}

}  // namespace echovault
