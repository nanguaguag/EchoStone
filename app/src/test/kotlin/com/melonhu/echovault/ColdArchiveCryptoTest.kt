package com.melonhu.echovault

import com.melonhu.echovault.crypto.ChunkedAesGcmCipher
import com.melonhu.echovault.crypto.ColdArchiveFormat
import com.melonhu.echovault.crypto.ColdKeyCustody
import com.melonhu.echovault.storage.StorageTierManager
import org.bouncycastle.crypto.InvalidCipherTextException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator

class ColdArchiveCryptoTest {
    @get:Rule val temp = TemporaryFolder()
    private val words = List(23) { "abandon" } + "art"
    private val custody by lazy {
        ColdKeyCustody(
            StorageTierManager(temp.newFolder("de"), { File(temp.root, "ce") }, { true }),
            File("src/main/assets/bip39-en.txt").readLines()
        )
    }

    @Test
    fun publicOnlyAndRecovery() {
        val pub = custody.enroll(words)
        assertEquals("67a399ebf029b0d9ad7076216bfcd75ba76722babde8be4596eec8d9ee21f931",
            pub.joinToString("") { "%02x".format(it) })
        val files = File(temp.root, "ce").walk().filter { it.isFile }.toList()
        assertEquals("cold.pub", files.single().name)
        assertArrayEquals(pub, files.single().readBytes())
        assertThrows(IllegalArgumentException::class.java) { custody.recover(List(24) { "abandon" }) {} }
        assertThrows(IllegalArgumentException::class.java) { custody.recover(custody.generate()) {} }
        val reference = custody.recover(words) { it }
        assertArrayEquals(ByteArray(32), reference)
    }

    @Test
    fun optionalArgon() {
        val phrase = custody.generate()
        custody.enroll(phrase, "é")
        custody.recover(phrase, "e\u0301") {}
        assertThrows(IllegalArgumentException::class.java) { custody.recover(phrase) {} }
    }

    @Test
    fun authenticatedSliceAndIndependentReader() {
        val hot = ChunkedAesGcmCipher(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
        val plain = ByteArray(145000) { (it % 251).toByte() }
        val sources = (0..2).associate {
            UUID.randomUUID() to temp.newFile("$it.opus.enc").apply {
                outputStream().use { out -> hot.seal(plain.inputStream(), plain.size.toLong(), out) }
            }
        }
        val archive = ByteArrayOutputStream()
        val manifest = ColdArchiveFormat.pack(custody.enroll(words), sources, hot, archive)
        val bytes = archive.toByteArray()
        val entry = manifest.entries[1]
        val file = temp.newFile("day.cold").apply { writeBytes(bytes) }
        val cli = ProcessBuilder("node", "../scripts/read_cold_archive.mjs", file.path, entry.uuid.toString()).start()
        cli.outputStream.bufferedWriter().use { it.write(words.joinToString(" ")) }
        assertArrayEquals(plain, cli.inputStream.readBytes())
        assertEquals(0, cli.waitFor())
        val ranges = mutableListOf<Long>()
        fun read() = custody.recover(words) { key ->
            val output = ByteArrayOutputStream()
            ColdArchiveFormat.extract(manifest.header, entry, key, 66000, 123, output) { pos, length ->
                ranges.add(pos)
                bytes.copyOfRange(pos.toInt(), pos.toInt() + length)
            }
            output.toByteArray()
        }
        assertArrayEquals(plain.copyOfRange(66000, 66123), read())
        val first = entry.offset.toInt() + 24
        val second = first + 65552
        assertEquals(listOf(entry.offset, second.toLong()), ranges)
        bytes[second] = bytes[second].inc()
        assertThrows(InvalidCipherTextException::class.java) { read() }
        bytes.copyInto(bytes, second, first, second)
        assertThrows(InvalidCipherTextException::class.java) { read() }
    }
}
