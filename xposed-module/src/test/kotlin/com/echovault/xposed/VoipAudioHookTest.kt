package com.echovault.xposed

import java.nio.ByteBuffer
import java.nio.ByteOrder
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
        assertFalse(ring.offer(byteArrayOf(1, 2), 3, 1))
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
    fun ringAlignsFramesAndHandlesShortsAndByteBuffersWithoutPositionShift() {
        val ring = NonBlockingPcmRing(slotCount = 2, maxSlotBytes = 6)
        // Stereo PCM16 = 4-byte frames; usableSlot = 4 bytes even though maxSlotBytes = 6.
        assertTrue(ring.offer(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9), 0, 9, frameBytes = 4))
        val out = ByteArray(6)
        assertEquals(4, ring.poll(out))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), out.copyOfRange(0, 4))
        assertEquals(4, ring.poll(out))
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), out.copyOfRange(0, 4))

        assertTrue(ring.offerShorts(shortArrayOf(0x0102, -1), 0, 2, channels = 1))
        assertEquals(4, ring.poll(out))
        assertArrayEquals(byteArrayOf(0x02, 0x01, 0xFF.toByte(), 0xFF.toByte()), out.copyOfRange(0, 4))

        val bb = ByteBuffer.allocateDirect(6).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(byteArrayOf(10, 20, 30, 40, 50, 60))
        bb.position(2)
        assertTrue(ring.offerByteBuffer(bb, startPos = 2, byteCount = 4, frameBytes = 2))
        assertEquals(2, bb.position())
        assertEquals(4, ring.poll(out))
        assertArrayEquals(byteArrayOf(30, 40, 50, 60), out.copyOfRange(0, 4))
    }

    @Test
    fun processFilterAndMonoMixerHandleVoipFormatsSafely() {
        assertTrue(VoipAudioHook.shouldHookProcess("com.tencent.mm", "com.tencent.mm"))
        assertTrue(VoipAudioHook.shouldHookProcess("com.tencent.mm", "com.tencent.mm:voip"))
        assertTrue(VoipAudioHook.shouldHookProcess("com.tencent.mobileqq", "com.tencent.mobileqq:video"))
        assertFalse(VoipAudioHook.shouldHookProcess("com.tencent.mm", "com.tencent.mm:push"))
        assertFalse(VoipAudioHook.shouldHookProcess("com.tencent.mm", "com.tencent.mm:appbrand0"))

        val down = ByteArray(12) // 3 stereo frames @ 48 kHz -> 1 mono frame @ 16 kHz (saturating +25000)
        val downBb = ByteBuffer.wrap(down).order(ByteOrder.LITTLE_ENDIAN)
        repeat(3) {
            downBb.putShort(25000)
            downBb.putShort(25000)
        }
        val up = ByteArray(2) // 1 mono frame @ 16 kHz (+20000) -> 25000 + 20000 clips to 32767
        ByteBuffer.wrap(up).order(ByteOrder.LITTLE_ENDIAN).putShort(20000)
        val mixed = ByteArray(8)
        val mixedLen = VoipAudioHook.resampleAndMixToMono16k(
            down, down.size, 48000, 2,
            up, up.size, 16000, 1,
            mixed
        )
        assertEquals(2, mixedLen)
        assertEquals(32767.toShort(), ByteBuffer.wrap(mixed).order(ByteOrder.LITTLE_ENDIAN).short)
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
