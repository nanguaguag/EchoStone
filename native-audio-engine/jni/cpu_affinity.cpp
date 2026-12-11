#include <sched.h>

#include <array>
#include <cstdio>
#include <limits>

namespace echovault::jni {
namespace {

bool choose_little_cores(const cpu_set_t& allowed, const char* metric, cpu_set_t& little) noexcept {
    std::array<long, CPU_SETSIZE> values{};
    long lowest = std::numeric_limits<long>::max();
    long highest = 0;
    for (int cpu = 0; cpu < CPU_SETSIZE; ++cpu) {
        if (!CPU_ISSET(cpu, &allowed)) {
            continue;
        }

        std::array<char, 128> path{};
        std::snprintf(path.data(), path.size(), "/sys/devices/system/cpu/cpu%d/%s", cpu, metric);
        auto* file = std::fopen(path.data(), "r");
        if (!file) {
            continue;
        }
        long value = 0;
        const int scanned = std::fscanf(file, "%ld", &value);
        std::fclose(file);
        if (scanned != 1 || value <= 0) {
            continue;
        }
        values[cpu] = value;
        lowest = value < lowest ? value : lowest;
        highest = value > highest ? value : highest;
    }

    if (highest <= lowest) {
        return false;
    }
    CPU_ZERO(&little);
    for (int cpu = 0; cpu < CPU_SETSIZE; ++cpu) {
        if (values[cpu] == lowest) {
            CPU_SET(cpu, &little);
        }
    }
    return true;
}

}  // namespace

bool pin_calling_thread_to_little_cores() noexcept {
    cpu_set_t allowed;
    if (sched_getaffinity(0, sizeof(allowed), &allowed) != 0) {
        return false;
    }

    cpu_set_t little;
    if (!choose_little_cores(allowed, "cpu_capacity", little) &&
        !choose_little_cores(allowed, "cpufreq/cpuinfo_max_freq", little)) {
        return false;
    }
    return sched_setaffinity(0, sizeof(little), &little) == 0;
}

}  // namespace echovault::jni
