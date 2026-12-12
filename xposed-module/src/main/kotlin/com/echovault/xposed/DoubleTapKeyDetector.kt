package com.echovault.xposed

internal class DoubleTapKeyDetector {
    private var last = -1L

    fun down(timeMs: Long, repeat: Int): Boolean {
        if (repeat != 0) return false
        val matched = last >= 0 && timeMs - last in 1L..400L
        last = if (matched) -1L else timeMs
        return matched
    }
}
