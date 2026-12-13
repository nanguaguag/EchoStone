package com.melonhu.echovault.crypto

import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.math.ec.rfc7748.X25519
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal fun expand(secret: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(salt, mac.algorithm))
    val prk = mac.doFinal(secret)
    try {
        mac.init(SecretKeySpec(prk, mac.algorithm))
        mac.update(info)
        return mac.doFinal(byteArrayOf(1))
    } finally {
        prk.fill(0)
    }
}

internal fun publicKey(secret: ByteArray): ByteArray {
    require(secret.size == 32)
    return ByteArray(32).also { X25519.generatePublicKey(secret, 0, it, 0) }
}

/** Single-use archive writer. All offsets are absolute, including the record prefix. */
internal object ColdArchiveFormat {
    const val HEADER = 72
    const val CHUNK = 65536
    private val magic = "EVCOLD01".toByteArray()

    data class Entry(val uuid: UUID, val offset: Long, val size: Long) {
        init {
            require(size in 1..(1L shl 40) && offset >= HEADER)
        }
        val length = 24 + size + 16 * ((size + CHUNK - 1) / CHUNK)
        val prefix = ByteBuffer.allocate(24).putLong(uuid.mostSignificantBits)
            .putLong(uuid.leastSignificantBits).putLong(size).array()
    }

    data class Manifest(val header: ByteArray, val entries: List<Entry>)

    private fun shared(secret: ByteArray, peer: ByteArray): ByteArray {
        require(secret.size == 32 && peer.size == 32)
        return ByteArray(32).also { require(X25519.calculateAgreement(secret, 0, peer, 0, it, 0)) }
    }

    fun pack(
        recipient: ByteArray, sources: Map<UUID, File>, hot: ChunkedAesGcmCipher, output: OutputStream,
        checkpoint: () -> Unit = {}
    ): Manifest {
        require(sources.isNotEmpty())
        val ephemeral = ByteArray(32).also(SecureRandom()::nextBytes)
        val header = magic + publicKey(ephemeral) + recipient
        val secret = try { shared(ephemeral, recipient) } finally { ephemeral.fill(0) }
        val buffer = ByteArray(CHUNK)
        try {
            output.write(header)
            var offset = HEADER.toLong()
            val entries = sources.map { (id, file) ->
                RandomAccessFile(file, "r").use { source ->
                    hot.open(source).use { reader ->
                        val entry = Entry(id, offset, reader.length)
                        output.write(entry.prefix)
                        val input = DataInputStream(reader)
                        var remaining = entry.size
                        var index = 0
                        while (remaining > 0) {
                            checkpoint()
                            val count = minOf(remaining, CHUNK.toLong()).toInt()
                            input.readFully(buffer, 0, count)
                            output.write(crypt(true, header, entry, secret, index++, buffer, count))
                            remaining -= count
                        }
                        offset = Math.addExact(offset, entry.length)
                        entry
                    }
                }
            }
            return Manifest(header, entries)
        } finally {
            buffer.fill(0)
            secret.fill(0)
        }
    }

    fun extract(
        header: ByteArray, entry: Entry, privateKey: ByteArray, start: Long, count: Long,
        output: OutputStream, fetch: (Long, Int) -> ByteArray
    ) {
        require(header.size == HEADER && header.copyOf(8).contentEquals(magic))
        require(publicKey(privateKey).contentEquals(header.copyOfRange(40, HEADER)))
        require(start in 0..entry.size && count in 1..(entry.size - start))
        require(fetch(entry.offset, 24).contentEquals(entry.prefix))
        val secret = shared(privateKey, header.copyOfRange(8, 40))
        try {
            var pos = start
            while (pos < start + count) {
                val index = (pos / CHUNK).toInt()
                val base = index.toLong() * CHUNK
                val length = minOf(entry.size - base, CHUNK.toLong()).toInt() + 16
                val bytes = fetch(Math.addExact(entry.offset, 24 + base + 16L * index), length)
                require(bytes.size == length)
                val plain = crypt(false, header, entry, secret, index, bytes, length)
                try {
                    val end = minOf(start + count, base + plain.size)
                    output.write(plain, (pos - base).toInt(), (end - pos).toInt())
                    pos = end
                } finally {
                    plain.fill(0)
                }
            }
        } finally {
            secret.fill(0)
        }
    }

    private fun crypt(
        encrypt: Boolean, header: ByteArray, entry: Entry, secret: ByteArray, index: Int,
        bytes: ByteArray, length: Int
    ): ByteArray {
        val info = entry.prefix + ByteBuffer.allocate(8).putLong(entry.offset).array()
        val nonce = ByteBuffer.allocate(12).putLong(0).putInt(index).array()
        val key = expand(secret, header, info)
        val cipher = ChaCha20Poly1305()
        try {
            cipher.init(encrypt, AEADParameters(KeyParameter(key), 128, nonce, header + info + nonce))
            val result = ByteArray(cipher.getOutputSize(length))
            try {
                val used = cipher.processBytes(bytes, 0, length, result, 0)
                check(used + cipher.doFinal(result, used) == result.size)
                return result
            } catch (failure: Exception) {
                result.fill(0)
                throw failure
            }
        } finally {
            key.fill(0)
        }
    }
}
