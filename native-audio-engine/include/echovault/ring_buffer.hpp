#pragma once

#include <cstddef>
#include <cstdint>
#include <span>
#include <vector>

namespace echovault {

/**
 * Fixed-capacity circular PCM sample buffer for pre-roll capture (3-5 seconds).
 * Performs zero heap allocations once initialized.
 */
class PcmRingBuffer final {
public:
    explicit PcmRingBuffer(std::size_t capacity_samples = 0);

    void reserve(std::size_t capacity_samples);
    void clear() noexcept;
    void shred() noexcept {
        for (volatile auto& value : storage_) value = 0;
        clear();
    }

    void push(std::span<const int16_t> samples) noexcept;

    /**
     * Copies stored samples in chronological order into dst without resizing dst past capacity.
     * Returns the number of samples written to dst.
     */
    std::size_t read_chronological(std::span<int16_t> dst) const noexcept;

    [[nodiscard]] std::size_t size() const noexcept { return count_; }
    [[nodiscard]] std::size_t capacity() const noexcept { return storage_.size(); }

private:
    std::vector<int16_t> storage_;
    std::size_t write_pos_ = 0;
    std::size_t count_ = 0;
};

}  // namespace echovault
