package com.melonhu.echovault

import com.melonhu.echovault.core.ai.ModelAsset
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.core.ai.SenseVoiceParser
import com.melonhu.echovault.storage.StorageTierManager
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class AiModelAndParserTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun verifiesBeforeReplacingAndCleansPart() {
        val bytes = byteArrayOf(1, 3, 7)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val asset = ModelAsset("test.onnx", 3, digest)
        ModelManager.importVerified(temp.root, asset) { bytes.inputStream() }
        for (bad in listOf(ByteArray(3), ByteArray(1), ByteArray(10))) {
            assertThrows(IOException::class.java) {
                ModelManager.importVerified(temp.root, asset) { bad.inputStream() }
            }
            assertFalse(File(temp.root, "test.onnx.part").exists())
            assertArrayEquals(bytes, File(temp.root, asset.name).readBytes())
        }
    }

    @Test
    fun lockedAndAbsentFailBeforeInference() {
        var unlocked = false
        val storage = StorageTierManager(temp.root, { check(unlocked); temp.root }, { unlocked })
        val manager = ModelManager(storage)
        assertThrows(IllegalStateException::class.java) { manager.verified(ModelManager.sense) }
        unlocked = true
        assertThrows(IOException::class.java) { manager.verified(ModelManager.sense) }
    }

    @Test
    fun extractsTagsAndMilliseconds() {
        val row = SenseVoiceParser.parse("<|zh|><|HAPPY|><|Laughter|>你好")
        assertEquals("zh", row.language)
        assertEquals("HAPPY", row.emotion)
        assertEquals("laughter", row.event)
        assertEquals("你好", row.text)
        assertEquals(1250L, SenseVoiceParser.millis(20000))
    }

    @Test
    fun verifiedUsesFastCacheUntilForceFullOrInvalidated() {
        val bytes = ByteArray(160_000) { (it % 251).toByte() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val asset = ModelAsset("cached_test.onnx", bytes.size.toLong(), digest)
        val storage = StorageTierManager(temp.root, { temp.root }, { true })
        val modelsDir = storage.ceModelsDir().apply { mkdirs() }
        ModelManager.importVerified(modelsDir, asset) { bytes.inputStream() }
        val manager = ModelManager(storage)
        val file = manager.verified(asset)
        assertTrue(File(modelsDir, ".verified.cache").isFile)
        // Corrupt middle byte while keeping size & mtime constant: fast cache hits, forceFull rejects.
        val mtime = file.lastModified()
        java.io.RandomAccessFile(file, "rw").use { raf ->
            raf.seek(80_000L)
            raf.write(bytes[80_000].toInt() xor 0xFF)
        }
        file.setLastModified(mtime)
        assertEquals(file.path, manager.verified(asset, forceFull = false).path)
        assertThrows(IOException::class.java) { manager.verified(asset, forceFull = true) }
        ModelManager.invalidateCache(modelsDir, asset)
        assertThrows(IOException::class.java) { manager.verified(asset, forceFull = false) }
    }
}
