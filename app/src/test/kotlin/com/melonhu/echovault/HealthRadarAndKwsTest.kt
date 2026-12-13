package com.melonhu.echovault

import com.melonhu.echovault.audio.KwsTriggerDetector
import com.melonhu.echovault.core.ai.AcousticCounts
import com.melonhu.echovault.storage.SegmentRecord
import org.junit.Assert.*
import org.junit.Test

class HealthRadarAndKwsTest {
    @Test
    fun distinctWindowsAndCalibration() {
        val counts = AcousticCounts()
        assertEquals("speech", AcousticCounts.label(0))
        assertEquals("alarm", AcousticCounts.label(388))
        counts.observe(setOf(43, 47), 0, 5000, true)
        assertNull(counts.exposureMs)
        counts.observe(setOf(47), 5000, 5000, true, 85.0)
        counts.observe(setOf(49), 10000, 5000, true, 86.0)
        counts.observe(setOf(41, 47), 15000, 5000, true)
        assertEquals(1, counts.snore)
        assertEquals(1, counts.gaps)
        assertEquals(2, counts.cough)
        assertEquals(1, counts.sneeze)
        assertEquals(5000L, counts.exposureMs)
    }

    @Test
    fun optInAndReset() {
        val detector = KwsTriggerDetector("灵感")
        detector.observe("其他")
        assertEquals(0, detector.flags)
        detector.observe("灵感")
        assertEquals(SegmentRecord.FLAG_PINNED or SegmentRecord.FLAG_INSPIRATION, detector.flags)
        detector.reset()
        assertEquals(0, detector.flags)
        assertEquals(0, KwsTriggerDetector("").apply { observe("") }.flags)
    }
}
