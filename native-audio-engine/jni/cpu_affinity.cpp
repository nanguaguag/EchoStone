#include <android/log.h>
#include <dirent.h>
#include <sched.h>
#include <unistd.h>

#include <algorithm>
#include <cstdlib>
#include <fstream>
#include <vector>

namespace echovault::jni {

namespace {
constexpr const char* kLogTag = "EchoVaultNative";
}

bool pin_calling_thread_to_little_cores() noexcept {
    struct CpuCap {
        int cpu_id;
        long max_freq_khz;
    };

    std::vector<CpuCap> cpus;
    DIR* dir = opendir("/sys/devices/system/cpu");
    if (dir == nullptr) {
        return false;
    }

    dirent* entry = nullptr;
    while ((entry = readdir(dir)) != nullptr) {
        if (entry->d_name[0] != 'c' || entry->d_name[1] != 'p' || entry->d_name[2] != 'u') {
            continue;
        }
        char* endptr = nullptr;
        const long id = std::strtol(entry->d_name + 3, &endptr, 10);
        if (endptr == entry->d_name + 3 || *endptr != '\0' || id < 0 || id >= CPU_SETSIZE) {
            continue;
        }

        const std::string freq_path =
            std::string("/sys/devices/system/cpu/") + entry->d_name + "/cpufreq/cpuinfo_max_freq";
        std::ifstream freq_file(freq_path);
        long freq = 0;
        if (freq_file >> freq) {
            cpus.push_back(CpuCap{static_cast<int>(id), freq});
        }
    }
    closedir(dir);

    if (cpus.empty()) {
        return false;
    }

    const long min_freq = std::min_element(
        cpus.begin(), cpus.end(),
        [](const CpuCap& a, const CpuCap& b) { return a.max_freq_khz < b.max_freq_khz; })
                              ->max_freq_khz;

    cpu_set_t cpuset;
    CPU_ZERO(&cpuset);
    int pinned_count = 0;
    for (const auto& cpu : cpus) {
        if (cpu.max_freq_khz <= min_freq) {
            CPU_SET(cpu.cpu_id, &cpuset);
            ++pinned_count;
        }
    }

    if (pinned_count == 0) {
        return false;
    }

    const int rc = sched_setaffinity(0, sizeof(cpu_set_t), &cpuset);
    if (rc != 0) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "sched_setaffinity failed rc=%d", rc);
        return false;
    }
    __android_log_print(ANDROID_LOG_INFO, kLogTag, "Pinned audio thread to %d LITTLE cores", pinned_count);
    return true;
}

}  // namespace echovault::jni
