package com.echovault.xposed

/** Input-thread only. No key consumption, IPC, logging or framework state changes. */
internal class PowerSosDetector {
    private val times = LongArray(5)
    private var count = 0

    fun observe(down: Boolean, repeat: Int, timeMs: Long): Boolean {
        if (!down || repeat != 0 || timeMs < 0) return false
        if (count > 0 && timeMs <= times[count - 1]) {
            if (timeMs == times[count - 1]) return false
            count = 0
        }
        while (count > 0 && timeMs - times[0] > 2500) {
            for (i in 1 until count) times[i - 1] = times[i]
            count--
        }
        times[count++] = timeMs
        if (count < times.size) return false
        count = 0
        return true
    }
}
