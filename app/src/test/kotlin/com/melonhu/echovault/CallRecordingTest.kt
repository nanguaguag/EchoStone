package com.melonhu.echovault

import com.melonhu.echovault.audio.CallPcmFormat
import com.melonhu.echovault.audio.PcmCaptureSource
import com.melonhu.echovault.audio.openCallFormat
import com.melonhu.echovault.service.CallMetadataExtractor
import com.melonhu.echovault.service.selectActiveCall
import com.melonhu.echovault.storage.CallDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class CallRecordingTest {
    @Test
    fun callSelectionStartsOnActiveAndReleasesOnDisconnect() {
        val states = linkedMapOf("primary" to "DIALING", "secondary" to "RINGING")
        fun select(current: String?) = selectActiveCall(current, states.keys) { states[it] == "ACTIVE" }
        assertNull(select(null))
        states["primary"] = "ACTIVE"
        assertEquals("primary", select(null))
        states["secondary"] = "ACTIVE"
        assertEquals("primary", select("primary"))
        states["primary"] = "DISCONNECTED"
        assertEquals("secondary", select("primary"))
        states.remove("secondary")
        assertNull(select("secondary"))
    }

    @Test
    fun voiceCallPrefersStereoAndFallsBackToMonoAtSameSampleRate() {
        val stereo = FakeSource(acceptedChannels = 2)
        assertEquals(CallPcmFormat(16000, 2), openCallFormat(stereo) { true })
        assertEquals(listOf(Triple(16000, 2, 32000)), stereo.attempts)

        val mono = FakeSource(acceptedChannels = 1)
        assertEquals(CallPcmFormat(16000, 1), openCallFormat(mono) { true })
        assertEquals(listOf(Triple(16000, 2, 32000), Triple(16000, 1, 16000)), mono.attempts)
        val unavailable = FakeSource(acceptedChannels = 0)
        assertNull(openCallFormat(unavailable) { false })
        assertEquals(emptyList<Triple<Int, Int, Int>>(), unavailable.attempts)
    }

    @Test
    fun peerDisplayAndHashExcludeRawNumber() {
        val raw = "13800138000"
        val salt = ByteArray(32) { 42 }
        val peer = CallMetadataExtractor.redact(raw, CallDirection.OUT, salt)
        assertEquals(64, peer.numberHash?.length)
        assertFalse(peer.displayRedacted.contains(raw))
        assertFalse(peer.displayRedacted.any(Char::isDigit))
        assertEquals(peer, CallMetadataExtractor.redact("138 001 38000", CallDirection.OUT, salt))
        assertNull(CallMetadataExtractor.redact(null, CallDirection.IN, salt).numberHash)
    }

    private class FakeSource(private val acceptedChannels: Int) : PcmCaptureSource {
        val attempts = mutableListOf<Triple<Int, Int, Int>>()

        override fun open(sampleRateHz: Int, channels: Int, bufferBytes: Int): Boolean {
            attempts += Triple(sampleRateHz, channels, bufferBytes)
            return channels == acceptedChannels
        }

        override fun read(directBuffer: ByteBuffer, byteCount: Int) = error("Reads are outside format probing")
        override fun interruptRead() = Unit
        override fun close() = Unit
    }
}
