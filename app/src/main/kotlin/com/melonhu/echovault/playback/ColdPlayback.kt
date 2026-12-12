package com.melonhu.echovault.playback

import com.melonhu.echovault.core.sync.ColdRemote
import com.melonhu.echovault.crypto.ColdArchiveFormat
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** Caller supplies a temporary private key inside a recovery or authenticated escrow session. */
internal class ColdPlayback(
    private val store: SqlcipherSegmentStore,
    private val remote: ColdRemote,
    private val secret: ByteArray
) {
    fun open(row: SegmentRecord): InputStream {
        val key = requireNotNull(row.coldArchiveKey)
        val archive = checkNotNull(store.coldObject(key, true))
        val offset = requireNotNull(row.coldByteOffset)
        val prefix = remote.range(key, offset, 24, archive.size)
        val size = java.nio.ByteBuffer.wrap(prefix).getLong(16)
        val entry = ColdArchiveFormat.Entry(UUID.fromString(row.segmentUuid), offset, size)
        check(entry.length == row.coldByteLength && entry.offset <= archive.size - entry.length)
        return ChunkInputStream(size) { start, count, out ->
            ColdArchiveFormat.extract(archive.header, entry, secret, start, count.toLong(), out) { pos, length ->
                if (pos == offset) prefix else remote.range(key, pos, length, archive.size)
            }
        }
    }
}

internal class ChunkInputStream(
    private val size: Long, private val fetch: (Long, Int, OutputStream) -> Unit
) : InputStream() {
    private val buffer = ByteArray(ColdArchiveFormat.CHUNK)
    private var position = 0L
    private var closed = false

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one) < 0) -1 else one[0].toInt() and 255
    }

    override fun read(bytes: ByteArray, off: Int, len: Int): Int {
        check(!closed)
        require(off >= 0 && len >= 0 && off <= bytes.size - len)
        if (len == 0) return 0
        if (position == size) return -1
        val start = (position % buffer.size).toInt()
        if (start == 0) {
            val count = minOf(size - position, buffer.size.toLong()).toInt()
            var used = 0
            fetch(position, count, object : OutputStream() {
                override fun write(value: Int) { buffer[used++] = value.toByte() }
                override fun write(b: ByteArray, offset: Int, length: Int) {
                    b.copyInto(buffer, used, offset, offset + length)
                    used += length
                }
            })
            check(used == count)
        }
        val n = minOf(len.toLong(), size - position, (buffer.size - start).toLong()).toInt()
        buffer.copyInto(bytes, off, start, start + n)
        position += n
        return n
    }

    override fun close() {
        buffer.fill(0)
        closed = true
    }
}
