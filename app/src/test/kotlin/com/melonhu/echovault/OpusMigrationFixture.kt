package com.melonhu.echovault

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun opusFixture(): ByteArray {
    val head = "OpusHead".toByteArray() + ByteArray(11)
    return page(2, head) + page(0, "OpusTags".toByteArray()) + page(4, byteArrayOf(1, 2, 3))
}

private fun page(flags: Int, payload: ByteArray): ByteArray {
    val data = ByteBuffer.allocate(28 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
    data.put("OggS".toByteArray()).put(0).put(flags.toByte()).putLong(0).putInt(1)
        .putInt(0).putInt(0).put(1).put(payload.size.toByte()).put(payload)
    var crc = 0
    for (byte in data.array()) {
        crc = crc xor ((byte.toInt() and 0xff) shl 24)
        repeat(8) { crc = (crc shl 1) xor if (crc < 0) 0x04c11db7 else 0 }
    }
    data.putInt(22, crc)
    return data.array()
}
