package com.melonhu.echovault

import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.core.ai.SpeakerClusters
import com.melonhu.echovault.storage.Voice
import com.melonhu.echovault.storage.normalize
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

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
    fun rejectsSameSizeInvalidCamp() {
        val model = ModelManager.camp
        assertTrue(model in ModelManager.assets)
        assertThrows(IOException::class.java) {
            ModelManager.importVerified(temp.root, model) { ByteArray(model.size.toInt()).inputStream() }
        }
        assertTrue(temp.root.listFiles().orEmpty().isEmpty())
    }
}
