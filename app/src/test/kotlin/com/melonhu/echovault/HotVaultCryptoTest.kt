package com.melonhu.echovault

import com.melonhu.echovault.audio.CaptureContext
import com.melonhu.echovault.audio.SegmentPublisher
import com.melonhu.echovault.audio.nativeengine.NativeCompletedSegment
import com.melonhu.echovault.crypto.ChunkedAesGcmCipher
import com.melonhu.echovault.crypto.DeSealingEnvelope
import com.melonhu.echovault.crypto.HotVaultKeyManager
import com.melonhu.echovault.storage.SegmentIndex
import com.melonhu.echovault.storage.StorageTierManager
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.spec.SecretKeySpec

class HotVaultCryptoTest {
    @get:Rule val temp = TemporaryFolder()
    private val random = SecureRandom()
    private val cipher = ChunkedAesGcmCipher(SecretKeySpec(ByteArray(32).also(random::nextBytes), "AES"))
    private val bytes = ByteArray(150000).also(random::nextBytes)

    private fun read(file: File, offset: Long = 0) = RandomAccessFile(file, "r").use {
        cipher.open(it).use { reader ->
            reader.seek(offset)
            reader.readBytes()
        }
    }

    @Test
    fun authenticatedSeekAndTampering() {
        val file = temp.newFile()
        file.outputStream().use { cipher.seal(bytes.inputStream(), bytes.size.toLong(), it) }
        assertArrayEquals(bytes, read(file))
        for (offset in listOf(65530, 65536, 140000, bytes.size)) {
            assertArrayEquals(bytes.copyOfRange(offset, bytes.size), read(file, offset.toLong()))
        }
        val original = file.readBytes()
        file.writeBytes(original.clone().apply { this[50] = (this[50].toInt() xor 1).toByte() })
        assertThrows(AEADBadTagException::class.java) { read(file) }
        val stride = 65536 + 28
        file.writeBytes(original.clone().apply { original.copyInto(this, 32 + stride, 32, 32 + stride) })
        assertThrows(AEADBadTagException::class.java) { read(file, 65536) }
        file.writeBytes(original.copyOf(original.size - 1))
        assertThrows(IOException::class.java) { read(file) }
    }

    @Test
    fun lockedPublicationAndInterruptedMigration() {
        var unlocked = false
        val pair = DeSealingEnvelope.newPair()
        val ce = temp.newFolder()
        val storage = StorageTierManager(temp.newFolder(), { check(unlocked); ce }, { unlocked })
        storage.keys = { check(unlocked); HotVaultKeyManager.Keys(cipher, pair.private) }
        val paths = storage.ensureActiveTierDirectories()
        val pub = File(paths.configDir, "sealing.pub")
        val store = InMemorySegmentStore()
        val index = SegmentIndex(storage, store)
        val publisher = SegmentPublisher(storage, paths, index, "amb")
        assertFalse(publisher.prepare())
        pub.writeBytes(pair.public.encoded)
        assertTrue(publisher.prepare())
        val plain = File(publisher.captureDir, "20261212_123456_001_amb_0001.opus")
        plain.writeBytes(bytes)
        val event = NativeCompletedSegment(plain.path, "amb", 100, 1000, plain.length(), 16000, 1, 0)
        assertTrue(publisher.publish(event, CaptureContext(), null))
        assertFalse(plain.exists())
        val staged = File(paths.audioOutputDir, plain.name + ".enc")
        assertThrows(AEADBadTagException::class.java) {
            RandomAccessFile(staged, "r").use {
                DeSealingEnvelope(pub).open(it, DeSealingEnvelope.newPair().private).readBytes()
            }
        }
        assertTrue(index.migrateStaging().isEmpty())
        unlocked = true
        store.rejectInsert = true
        assertTrue(index.migrateStaging().isEmpty())
        assertTrue(staged.exists())
        store.rejectInsert = false
        val target = index.migrateStaging().single()
        assertFalse(staged.exists())
        assertArrayEquals(bytes, read(target))
        assertEquals(target.length(), store.recentSegments(2).single().sizeBytes)
    }

    @Test
    fun retryMigrationMatchesExistingCeFileAndUpdatesSizeBytes() {
        var unlocked = false
        val pair = DeSealingEnvelope.newPair()
        val ce = temp.newFolder()
        val storage = StorageTierManager(temp.newFolder(), { check(unlocked); ce }, { unlocked })
        storage.keys = { check(unlocked); HotVaultKeyManager.Keys(cipher, pair.private) }
        val paths = storage.ensureActiveTierDirectories()
        val pub = File(paths.configDir, "sealing.pub").apply { writeBytes(pair.public.encoded) }
        val store = InMemorySegmentStore()
        val index = SegmentIndex(storage, store)
        val publisher = SegmentPublisher(storage, paths, index, "amb")
        assertTrue(publisher.prepare())

        val plain = File(publisher.captureDir, "20261212_123457_002_amb_0002.opus").apply { writeBytes(bytes) }
        val event = NativeCompletedSegment(plain.path, "amb", 200, 1000, plain.length(), 16000, 1, 0)
        assertTrue(publisher.publish(event, CaptureContext(), null))
        val staged = File(paths.audioOutputDir, plain.name + ".enc")
        val sidecar = com.melonhu.echovault.storage.SegmentSidecar.read(staged)!!
        assertEquals(staged.length(), sidecar.sizeBytes)

        unlocked = true
        // Simulate a DE row already recorded in store with DE sizeBytes and an existing CE file from an interrupted move.
        store.insert(sidecar)
        val ceTarget = File(storage.ceAudioRoot(), "2026-12-12/123457_002_amb_0002.opus.enc")
        DeSealingEnvelope(pub).unsealToCeEncrypted(staged, ceTarget, pair.private, cipher)
        assertTrue(ceTarget.length() < staged.length())

        val migrated = index.migrateStaging().single()
        assertEquals(ceTarget, migrated)
        assertFalse(staged.exists())
        val updated = store.recentSegments(1).single()
        assertEquals(com.melonhu.echovault.storage.StorageTier.CE_HOT_VAULT, updated.storageTier)
        assertEquals(ceTarget.length(), updated.sizeBytes)
    }

    @Test
    fun readerThrowsIoExceptionAfterClose() {
        val file = temp.newFile()
        file.outputStream().use { cipher.seal(bytes.inputStream(), bytes.size.toLong(), it) }
        RandomAccessFile(file, "r").use { fd ->
            val reader = cipher.open(fd)
            assertTrue(reader.read(ByteArray(16)) > 0)
            reader.close()
            assertThrows(IOException::class.java) { reader.read(ByteArray(16)) }
            assertThrows(IOException::class.java) { reader.seek(0L) }
        }
    }
}
