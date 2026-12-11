package com.melonhu.echovault

import com.melonhu.echovault.audio.CaptureResult
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.audio.PcmCaptureLoop
import com.melonhu.echovault.audio.PcmCaptureSink
import com.melonhu.echovault.audio.PcmCaptureSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class CaptureLoopTest {
    @Test
    fun burstsReuseDirectBufferAndPreserveTimestampAcrossShortReads() {
        val events = mutableListOf<String>()
        val sink = FakeSink(events)
        val source = FakeSource(events, 16000, 8000, 16000)
        val loop = PcmCaptureLoop(16000, 1) { 10000L }
        val result = loop.capture(source, sink, { sink.lengths.size < 3 })

        assertEquals(CaptureResult.YIELDED, result)
        assertEquals(Triple(16000, 1, 16000), source.format)
        assertEquals(listOf(16000, 16000, 16000), source.readSizes)
        assertEquals(listOf(16000, 8000, 16000), sink.lengths)
        assertEquals(listOf(9500L, 10000L, 10250L), sink.timestamps)
        assertTrue(sink.buffers.first().isDirect)
        assertTrue(sink.buffers.all { it === sink.buffers.first() })
        assertEquals(listOf("open", "close", "flush"), events)
    }

    @Test
    fun externalMicBackoffReleasesSourceBeforeFlushingAndThenResumes() {
        val events = mutableListOf<String>()
        val sink = FakeSink(events)
        var mode = CaptureSourceMode.AMBIENT_GUARDIAN
        val source = FakeSource(events, 16000, 16000, 16000)
        source.onRead = { if (source.readSizes.size == 2) mode = CaptureSourceMode.EXTERNAL_APP_BACKOFF }
        val loop = PcmCaptureLoop(16000, 1)

        assertEquals(CaptureResult.YIELDED, loop.capture(source, sink, { mode == CaptureSourceMode.AMBIENT_GUARDIAN }))
        assertEquals(1, sink.lengths.size)
        assertFalse(source.isOpen)
        assertEquals(CaptureResult.YIELDED, loop.capture(source, sink, { mode == CaptureSourceMode.AMBIENT_GUARDIAN }))
        assertEquals(listOf("open", "close", "flush"), events)

        mode = CaptureSourceMode.AMBIENT_GUARDIAN
        assertEquals(CaptureResult.YIELDED, loop.capture(source, sink, { sink.lengths.size < 2 }))
        assertEquals(listOf("open", "close", "flush", "open", "close", "flush"), events)
        assertSame(sink.buffers[0], sink.buffers[1])
    }

    @Test
    fun failedReadClosesHardwareAndFlushesWithoutFeedingNative() {
        val events = mutableListOf<String>()
        val source = FakeSource(events, -6)
        val sink = FakeSink(events)
        assertEquals(CaptureResult.READ_FAILED, PcmCaptureLoop(16000, 1).capture(source, sink, { true }))
        assertEquals(listOf("open", "close", "flush"), events)
        assertTrue(sink.lengths.isEmpty())
    }

    private class FakeSource(private val events: MutableList<String>, vararg lengths: Int) : PcmCaptureSource {
        private val responses = lengths.iterator()
        var isOpen = false
        var onRead = {}
        var format: Triple<Int, Int, Int>? = null
        val readSizes = mutableListOf<Int>()

        override fun open(sampleRateHz: Int, channels: Int, bufferBytes: Int): Boolean {
            format = Triple(sampleRateHz, channels, bufferBytes)
            events += "open"
            isOpen = true
            return true
        }

        override fun read(directBuffer: ByteBuffer, byteCount: Int): Int {
            readSizes += byteCount
            onRead()
            return responses.next()
        }

        override fun interruptRead() = Unit

        override fun close() {
            isOpen = false
            events += "close"
        }
    }

    private class FakeSink(private val events: MutableList<String>) : PcmCaptureSink {
        val lengths = mutableListOf<Int>()
        val timestamps = mutableListOf<Long>()
        val buffers = mutableListOf<ByteBuffer>()

        override fun process(buffer: ByteBuffer, length: Int, timestampMs: Long): Boolean {
            lengths += length
            timestamps += timestampMs
            buffers += buffer
            return true
        }

        override fun flush() {
            events += "flush"
        }
    }
}
