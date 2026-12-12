package com.melonhu.echovault

import com.melonhu.echovault.sos.SliceClock
import com.melonhu.echovault.sos.SosSmsFallback
import org.junit.Assert.*
import org.junit.Test

class SosCoordinatorTest {
    @Test
    fun nineSlicesAndStop() {
        val clock = SliceClock()
        var exports = 0
        repeat(360) {
            if (clock.advance(500)) exports++
            assertEquals((it + 1) / 40, exports)
        }
        assertTrue(clock.finished)
        assertFalse(clock.advance(20000))
        assertEquals(180000L, clock.elapsed)
    }

    @Test
    fun draftRequiresOfflineConsentAndRecipient() {
        assertFalse(SosSmsFallback.allowed(true, true, "12345"))
        assertFalse(SosSmsFallback.allowed(false, false, "12345"))
        assertFalse(SosSmsFallback.allowed(false, true, ""))
        assertTrue(SosSmsFallback.allowed(false, true, "12345"))
        assertEquals("回".repeat(49) + "🎤", SosSmsFallback.excerpt("前" + "回".repeat(49) + "🎤"))
    }
}
