package com.melonhu.echovault

import com.melonhu.echovault.audio.KwsTriggerDetector
import com.melonhu.echovault.audio.LiveKwsBackend
import com.melonhu.echovault.core.ai.AcousticCounts
import com.melonhu.echovault.storage.SegmentRecord
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin

class HealthRadarAndKwsTest {
    @Test
    fun distinctWindowsBruxismAndSplCalibration() {
        val counts = AcousticCounts()
        assertEquals("speech", AcousticCounts.label(0))
        assertEquals("bruxism", AcousticCounts.label(53))
        assertEquals("alarm", AcousticCounts.label(388))
        counts.observe(setOf(43, 47, 53), 0, 5000, true)
        assertNull(counts.exposureMs)
        counts.observe(setOf(47), 5000, 5000, true, 85.0)
        counts.observe(setOf(49), 10000, 5000, true, 86.0)
        counts.observe(setOf(41, 47), 15000, 5000, true)
        assertEquals(1, counts.snore)
        assertEquals(1, counts.bruxism)
        assertEquals(1, counts.gaps)
        assertEquals(2, counts.cough)
        assertEquals(1, counts.sneeze)
        assertEquals(5000L, counts.exposureMs)

        // Loud sine (~0.6 amplitude -> RMS 0.424 -> -7.45 dBFS -> ~86.5 dB SPL > 85 dB).
        val loud = FloatArray(1600) { (0.6 * sin(2.0 * Math.PI * 1000.0 * it / 16000.0)).toFloat() }
        assertTrue(AcousticCounts.estimateSplDb(loud, loud.size) > 85.0)
        // Quiet signal (~0.001 amplitude -> -60 dBFS -> ~34 dB SPL < 85 dB).
        val quiet = FloatArray(1600) { (0.001 * sin(2.0 * Math.PI * 1000.0 * it / 16000.0)).toFloat() }
        assertTrue(AcousticCounts.estimateSplDb(quiet, quiet.size) < 50.0)
    }

    @Test
    fun liveKwsPcmHandoffConsumesFlagsAndResetsOnShred() {
        var resets = 0
        var closed = false
        var seenSamples = 0
        val fakeBackend = object : LiveKwsBackend {
            override fun acceptSamples(samples: FloatArray, count: Int): String? {
                seenSamples += count
                return if (seenSamples >= 320) "记下灵感" else null
            }
            override fun resetStream() {
                resets++
                seenSamples = 0
            }
            override fun close() {
                closed = true
            }
        }
        val detector = KwsTriggerDetector("灵感", fakeBackend, maxBurstSamples = 160)
        val pcm = ByteBuffer.allocateDirect(640).order(ByteOrder.LITTLE_ENDIAN)
        repeat(320) { pcm.putShort(16384) }
        pcm.flip()

        assertTrue(detector.feedPcm16(pcm, 640))
        assertEquals(320, seenSamples)
        assertEquals(SegmentRecord.FLAG_PINNED or SegmentRecord.FLAG_INSPIRATION, detector.flags)
        assertEquals(SegmentRecord.FLAG_PINNED or SegmentRecord.FLAG_INSPIRATION, detector.consumeFlags())
        assertEquals(0, detector.flags)

        // Shred/yield resets both flags and backend stream.
        detector.observe("灵感")
        assertNotEquals(0, detector.flags)
        detector.reset()
        assertEquals(0, detector.flags)
        assertEquals(1, resets)
        detector.close()
        assertTrue(closed)

        assertEquals(0, KwsTriggerDetector("").apply { observe("") }.flags)
    }

    @Test
    fun customKeywordEncodingValidatesBuiltInAndVocab() {
        val tokens = "小 1\n爱 2\n记 3\n录 4\n"
        val builtins = "x iǎo ài @小爱同学\n"
        assertEquals("", com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords("小爱同学", tokens, builtins))
        assertEquals("记 录 @记录", com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords("记录", tokens, builtins))
        assertNull(com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords("火星", tokens, builtins) { null })
        assertNull(com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords("   ", tokens, builtins)
            ?.takeIf { false })
        assertEquals("", com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords("   ", tokens, builtins))
    }

    @Test
    fun customKeywordEncodingSupportsWenetSpeechPartialPinyin() {
        val ppinyinTokens = """
            <blk> 0
            f 7
            zh 10
            y 11
            j 24
            l 31
            íng 32
            ì 36
            w 38
            g 43
            ǎn 47
            x 48
            ǎ 60
            è 79
            n 82
            ǚ 129
            iǎng 144
            èn 118
            uè 15
            ài 54
            e 163
        """.trimIndent()
        val builtins = "x iǎo ài t óng x ué @小爱同学\n"
        assertEquals(
            "j ì g è x iǎng f ǎ @记个想法",
            com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords(
                phrase = "记个想法",
                tokensText = ppinyinTokens,
                keywordsText = builtins,
                hanToPinyin = { "jì gè xiǎng fǎ" }
            )
        )
        assertEquals(
            "j ì g è l íng g ǎn @记个灵感",
            com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords(
                phrase = "记个灵感",
                tokensText = ppinyinTokens,
                keywordsText = builtins,
                hanToPinyin = { "jì gè líng gǎn" }
            )
        )
        assertEquals(
            "j ì g e x iǎng f ǎ @记个想法",
            com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords(
                phrase = "记个想法",
                tokensText = ppinyinTokens,
                keywordsText = builtins,
                hanToPinyin = { "jì ge xiǎng fǎ" }
            )
        )
        assertEquals(
            "n ǚ y uè w èn ài @女月问爱",
            com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords(
                phrase = "女月问爱",
                tokensText = ppinyinTokens,
                keywordsText = builtins,
                hanToPinyin = { "nǚ yuè wèn ài" }
            )
        )
        assertNull(
            com.melonhu.echovault.audio.SherpaLiveKwsBackend.encodeCustomKeywords(
                phrase = "不存在的字",
                tokensText = ppinyinTokens,
                keywordsText = builtins,
                hanToPinyin = { "bù cún zài de zì" }
            )
        )
    }

    @Test
    fun cedSkipsShortTrailingWindowsToPreventNativeShapeAbort() {
        assertFalse(AcousticCounts.shouldRunCedTagging(0))
        assertFalse(AcousticCounts.shouldRunCedTagging(1600))
        assertFalse(AcousticCounts.shouldRunCedTagging(AcousticCounts.MIN_CED_SAMPLES - 1))
        assertTrue(AcousticCounts.shouldRunCedTagging(AcousticCounts.MIN_CED_SAMPLES))
        assertTrue(AcousticCounts.shouldRunCedTagging(80000))
    }
}
