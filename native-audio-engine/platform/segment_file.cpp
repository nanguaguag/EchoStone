#include "segment_file.hpp"

#include <cerrno>
#include <cstdio>
#include <fcntl.h>
#include <unistd.h>

namespace echovault {
namespace {

bool write_all_fd(int fd, std::span<const uint8_t> bytes) noexcept {
    while (!bytes.empty()) {
        const auto written = ::write(fd, bytes.data(), bytes.size());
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

bool overwrite_fd(int fd) noexcept {
    if (fd < 0) return false;
    const auto size = ::lseek(fd, 0, SEEK_END);
    if (size < 0 || ::lseek(fd, 0, SEEK_SET) < 0) return false;
    constexpr uint8_t zeros[4096]{};
    for (off_t pos = 0; pos < size; pos += sizeof(zeros)) {
        const auto count = static_cast<std::size_t>(size - pos);
        if (!write_all_fd(fd, {zeros, count < sizeof(zeros) ? count : sizeof(zeros)})) return false;
    }
    int rc;
    do {
        rc = ::fsync(fd);
    } while (rc < 0 && errno == EINTR);
    return rc == 0;
}

}  // namespace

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
    return write_all_fd(fd_, bytes);
}

bool SegmentFile::overwrite() noexcept {
    return overwrite_fd(fd_);
}

bool SegmentFile::wipe_and_remove(const char* path) noexcept {
    if (!path || *path == '\0') return true;
    int fd = -1;
    do {
        fd = ::open(path, O_RDWR | O_NOFOLLOW | O_CLOEXEC);
    } while (fd < 0 && errno == EINTR);
    if (fd < 0) {
        if (errno == ENOENT) return true;
        return std::remove(path) == 0 && errno != ENOENT;
    }
    const bool wiped = overwrite_fd(fd);
    const bool closed = ::close(fd) == 0;
    const bool removed = std::remove(path) == 0 || errno == ENOENT;
    return wiped && closed && removed;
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
