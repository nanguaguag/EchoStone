#pragma once

#include <cstdint>
#include <span>

namespace echovault {

// Platform I/O used by the muxer. The descriptor has no stdio heap buffer.
class SegmentFile final {
public:
    SegmentFile() = default;
    ~SegmentFile();

    SegmentFile(const SegmentFile&) = delete;
    SegmentFile& operator=(const SegmentFile&) = delete;

    bool open(const char* path) noexcept;
    bool write(std::span<const uint8_t> bytes) noexcept;
    bool overwrite() noexcept;
    bool close() noexcept;
    static bool wipe_and_remove(const char* path) noexcept;

    [[nodiscard]] bool is_open() const noexcept { return fd_ >= 0; }

private:
    int fd_ = -1;
};

}  // namespace echovault
