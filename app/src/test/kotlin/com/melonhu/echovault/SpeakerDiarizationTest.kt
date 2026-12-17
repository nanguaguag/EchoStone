package com.melonhu.echovault

import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.core.ai.SpeakerClusters
import com.melonhu.echovault.core.ai.trimSilenceForEmbedding
import com.melonhu.echovault.storage.SpeakerProfileStore
import com.melonhu.echovault.storage.Voice
import com.melonhu.echovault.storage.normalize
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import kotlin.math.sqrt

class SpeakerDiarizationTest {
    @get:Rule val temp = TemporaryFolder()
    private val profiles = listOf(Voice("测试", true, normalize(floatArrayOf(8f, 0f))))

    @Test
    fun normalizedMatchUnknownClustersAndFilter() {
        val clusters = SpeakerClusters(profiles, false)
        assertEquals("本人 · 测试", clusters.assign(floatArrayOf(10f, 1f)))
        assertEquals("说话人 A", clusters.assign(floatArrayOf(0f, 1f)))
        assertEquals("说话人 B", clusters.assign(floatArrayOf(-1f, 0f)))
        assertEquals("说话人 A", clusters.assign(floatArrayOf(.1f, 5f)))
        assertNull(SpeakerClusters(profiles, true).assign(floatArrayOf(0f, 1f)))
        assertNull(SpeakerClusters(profiles, true).assign(null))
        assertThrows(IllegalArgumentException::class.java) { normalize(floatArrayOf(Float.NaN)) }
    }

    @Test
    fun campThresholdsAndCentroidMergePreventOverSplitting() {
        // Enrolled voice matches at real-world phone-mic cosine ~0.52 (above 0.48).
        val enrolledX = 0.52f
        val enrolledY = sqrt(1f - enrolledX * enrolledX)
        assertEquals("本人 · 测试", SpeakerClusters(profiles, false).assign(floatArrayOf(enrolledX, enrolledY)))

        // Two-pass assignAll promotes an entire cluster whose averaged centroid matches a profile
        // even when individual noisy turns sit slightly below the single-turn threshold (0.46 < 0.48).
        val profiles3d = listOf(Voice("测试", true, normalize(floatArrayOf(1f, 0f, 0f))))
        val twoPass = SpeakerClusters(profiles3d, false).assignAll(
            listOf(
                floatArrayOf(0.46f, 0.75f, 0.47f),
                floatArrayOf(0.46f, 0.75f, -0.47f)
            )
        )
        assertEquals(listOf("本人 · 测试", "本人 · 测试"), twoPass)

        // Same unknown speaker with moderate prosody drift (~0.56 cosine) merges into A
        // and shifts the cluster centroid so a third nearby sample also stays in A.
        val clusters = SpeakerClusters(emptyList(), false)
        assertEquals("说话人 A", clusters.assign(floatArrayOf(1f, 0f)))
        assertEquals("说话人 A", clusters.assign(floatArrayOf(0.56f, sqrt(1f - 0.56f * 0.56f))))
        assertEquals("说话人 A", clusters.assign(floatArrayOf(0.20f, sqrt(1f - 0.20f * 0.20f))))
        // Orthogonal / opposite speaker still splits cleanly into B.
        assertEquals("说话人 B", clusters.assign(floatArrayOf(-1f, 0f)))
    }

    @Test
    fun silenceTrimCompactsPausesAndPreservesQuietFallback() {
        // 3s buffer: 1s silence + 1.2s loud speech + 0.8s silence.
        val withPauses = FloatArray(48000) { idx -> if (idx in 16000 until 35200) 0.1f else 0.0f }
        val trimmed = trimSilenceForEmbedding(withPauses)
        assertTrue("Expected silence trimmed, got ${trimmed.size}", trimmed.size in 19200..22000)

        // Uniformly quiet speech must fall back rather than returning empty/short audio.
        val quiet = FloatArray(32000) { 0.005f }
        assertEquals(quiet.size, trimSilenceForEmbedding(quiet).size)
    }

    @Test
    fun rejectsSameSizeInvalidCamp() {
        val model = ModelManager.camp
        assertTrue(model in ModelManager.assets)
        assertThrows(IOException::class.java) {
            ModelManager.importVerified(temp.root, model) { ByteArray(model.size.toInt()).inputStream() }
        }
        assertTrue(temp.root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun assignAndAssignAllSurviveZeroAndNanEmbeddings() {
        val clusters = SpeakerClusters(profiles, knownOnly = false)
        assertEquals("未识别", clusters.assign(floatArrayOf(0f, 0f)))
        assertEquals("未识别", clusters.assign(floatArrayOf(Float.NaN, 1f)))

        val batch = clusters.assignAll(
            listOf(
                floatArrayOf(0f, 0f),
                floatArrayOf(8f, 0f),
                floatArrayOf(Float.POSITIVE_INFINITY, 0f),
                floatArrayOf(0f, 1f)
            )
        )
        assertEquals(listOf("未识别", "本人 · 测试", "未识别", "说话人 A"), batch)
    }

    @Test
    fun speakerLabelValidationRejectsReservedPrefixes() {
        assertEquals("张三", SpeakerProfileStore.validateLabel("  张三  "))
        assertThrows(IllegalArgumentException::class.java) {
            SpeakerProfileStore.validateLabel("${SpeakerProfileStore.SELF_PREFIX}张三")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpeakerProfileStore.validateLabel("${SpeakerProfileStore.AUTHORIZED_PREFIX}李四")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpeakerProfileStore.validateLabel("   ")
        }
    }
}
