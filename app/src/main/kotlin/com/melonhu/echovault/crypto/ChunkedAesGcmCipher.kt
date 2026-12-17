package com.melonhu.echovault.crypto

import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal fun atomicWrite(target: File, write: (OutputStream) -> Unit) {
    val dir = Files.createDirectories(requireNotNull(target.parentFile).toPath())
    val temp = Files.createTempFile(dir, ".seal-", ".part")
    try {
        FileOutputStream(temp.toFile()).use {
            write(it)
            it.fd.sync()
        }
        Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE)
    } finally {
        Files.deleteIfExists(temp)
    }
}

internal class ChunkedAesGcmCipher(private val key: SecretKey) {
    fun seal(input: InputStream, length: Long, out: OutputStream) {
        require(length in 1..MAX_SIZE)
        val header = ByteBuffer.allocate(HEADER).putInt(MAGIC).putInt(CHUNK).putLong(length)
            .put(ByteArray(16).also(random::nextBytes)).array()
        out.write(header)
        val source = DataInputStream(input)
        val buffer = ByteArray(CHUNK)
        var index = 0
        var remaining = length
        try {
            while (remaining > 0) {
                val count = minOf(remaining, CHUNK.toLong()).toInt()
                source.readFully(buffer, 0, count)
                val iv = ByteArray(12).also(random::nextBytes)
                out.write(iv)
                out.write(cipher(Cipher.ENCRYPT_MODE, header, index++, iv).doFinal(buffer, 0, count))
                remaining -= count
            }
            if (source.read() != -1) throw IOException("Unexpected trailing data")
        } finally {
            buffer.fill(0)
        }
    }

    private fun cipher(mode: Int, header: ByteArray, index: Int, iv: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, iv))
            updateAAD(header)
            updateAAD(ByteBuffer.allocate(4).putInt(index).array())
        }

    /** The caller owns the descriptor. Only authenticated chunks are exposed. */
    fun open(file: RandomAccessFile, offset: Long = 0): Reader = Reader(file, offset)

    inner class Reader(private val file: RandomAccessFile, private val base: Long) : InputStream() {
        private val header = ByteArray(HEADER)
        val length: Long
        private var position = 0L
        private var cached = -1
        private var buffer = ByteArray(0)
        @Volatile private var closed = false

        init {
            file.seek(base)
            file.readFully(header)
            val fields = ByteBuffer.wrap(header)
            if (fields.int != MAGIC || fields.int != CHUNK) throw IOException("Invalid vault format")
            length = fields.long
            val chunks = (length + CHUNK - 1) / CHUNK
            if (length !in 1..MAX_SIZE || file.length() != base + HEADER + length + chunks * 28) {
                throw IOException("Invalid segment length")
            }
        }

        fun seek(offset: Long) {
            if (closed) throw IOException("Stream closed")
            require(offset in 0..length)
            position = offset
        }

        override fun read(bytes: ByteArray, off: Int, len: Int): Int {
            if (closed) throw IOException("Stream closed")
            require(off >= 0 && len >= 0 && len <= bytes.size - off)
            if (len == 0) return 0
            if (position == length) return -1
            val index = (position / CHUNK).toInt()
            if (cached != index) {
                file.seek(base + HEADER + index.toLong() * (CHUNK + 28))
                val iv = ByteArray(12).also(file::readFully)
                val size = minOf(CHUNK.toLong(), length - index.toLong() * CHUNK).toInt()
                val encrypted = ByteArray(size + 16).also(file::readFully)
                val plain = try {
                    cipher(Cipher.DECRYPT_MODE, header, index, iv).doFinal(encrypted)
                } finally {
                    encrypted.fill(0)
                    iv.fill(0)
                }
                buffer.fill(0)
                buffer = plain
                cached = index
            }
            val start = (position % CHUNK).toInt()
            val count = minOf(len, buffer.size - start)
            buffer.copyInto(bytes, off, start, start + count)
            position += count
            return count
        }

        override fun read(): Int {
            val byte = ByteArray(1)
            return if (read(byte) < 0) -1 else byte[0].toInt() and 255
        }

        override fun close() {
            closed = true
            cached = -1
            buffer.fill(0)
        }
    }

    companion object {
        private const val MAGIC = 0x45564301
        private const val HEADER = 32
        private const val CHUNK = 65536
        private const val MAX_SIZE = 1L shl 40
        private val random = SecureRandom()
    }
}
