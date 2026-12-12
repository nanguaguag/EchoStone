#include "segment_file.hpp"

#include <cerrno>
#include <fcntl.h>
#include <unistd.h>

namespace echovault {

SegmentFile::~SegmentFile() {
    close();
}

bool SegmentFile::open(const char* path) noexcept {
    close();
    do {
        fd_ = ::open(path, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0600);
    } while (fd_ < 0 && errno == EINTR);
    return is_open();
}

bool SegmentFile::write(std::span<const uint8_t> bytes) noexcept {
    while (!bytes.empty()) {
        const auto written = ::write(fd_, bytes.data(), bytes.size());
        if (written < 0 && errno == EINTR) {
            continue;
        }
        if (written <= 0) {
            return false;
        }
        bytes = bytes.subspan(static_cast<std::size_t>(written));
    }
    return true;
}

bool SegmentFile::overwrite() noexcept {
    const auto size = ::lseek(fd_, 0, SEEK_END);
    if (size < 0 || ::lseek(fd_, 0, SEEK_SET) < 0) return false;
    constexpr uint8_t zeros[4096]{};
    for (off_t pos = 0; pos < size; pos += sizeof(zeros)) {
        const auto count = static_cast<std::size_t>(size - pos);
        if (!write({zeros, count < sizeof(zeros) ? count : sizeof(zeros)})) return false;
    }
    return ::fsync(fd_) == 0;
}

bool SegmentFile::close() noexcept {
    if (!is_open()) {
        return true;
    }
    const int fd = fd_;
    fd_ = -1;
    return ::close(fd) == 0;
}

}  // namespace echovault
