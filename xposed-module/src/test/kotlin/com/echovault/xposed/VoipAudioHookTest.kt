package com.echovault.xposed

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoipAudioHookTest {
    @Test
    fun nonBlockingRingPreservesFifoAndDropsOldestUnderBackpressure() {
        val ring = NonBlockingPcmRing(slotCount = 2, maxSlotBytes = 4)
        assertFalse(ring.offer(byteArrayOf(), 0, 0))
        assertTrue(ring.offer(byteArrayOf(1, 2, 3, 4), 0, 4))
        assertTrue(ring.offer(byteArrayOf(5, 6, 7, 8), 0, 4))
        // Third write overwrites oldest slot without blocking.
        assertTrue(ring.offer(byteArrayOf(9, 10, 11, 12), 0, 4))

        val out = ByteArray(4)
        assertEquals(4, ring.poll(out))
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), out)
        assertEquals(4, ring.poll(out))
        assertArrayEquals(byteArrayOf(9, 10, 11, 12), out)
        assertEquals(0, ring.poll(out))
    }

    @Test
    fun capturePolicyRewriteRespectsUserOptIn() {
        // Opted-in: ALLOW_CAPTURE_BY_NONE (3) -> ALLOW_CAPTURE_BY_SYSTEM (2).
        assertEquals(2, VoipAudioHook.rewriteCapturePolicy(3, optInEnabled = true))
        // Already allowed by all (1) stays unchanged.
        assertEquals(1, VoipAudioHook.rewriteCapturePolicy(1, optInEnabled = true))
        // Opted-out: never modifies target app capture policy.
        assertEquals(3, VoipAudioHook.rewriteCapturePolicy(3, optInEnabled = false))
    }

    @Test
    fun guardCallbackSwallowsLinkageAndRuntimeErrors() {
        guardCallback { throw NoSuchMethodError("simulated target app update") }
        guardCallback { throw LinkageError("simulated ART linkage change") }
        guardCallback { throw IllegalStateException("simulated runtime mismatch") }
    }
}
