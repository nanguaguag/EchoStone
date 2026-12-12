package com.echovault.xposed

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubleTapKeyDetectorTest {
    @Test
    fun inclusiveDeadlineNoRepeatAndNoTripleTrigger() {
        val detector = DoubleTapKeyDetector()
        assertFalse(detector.down(0, 0))
        assertFalse(detector.down(300, 1))
        assertTrue(detector.down(400, 0))
        assertFalse(detector.down(500, 0))
        assertFalse(detector.down(901, 0))
        assertTrue(detector.down(950, 0))
    }
}
