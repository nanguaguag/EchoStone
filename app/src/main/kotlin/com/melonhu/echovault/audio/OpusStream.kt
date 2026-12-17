package com.melonhu.echovault.audio

import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine
import java.io.DataInputStream
import java.io.InputStream

/** EchoVault muxer profile: complete 20 ms packets, one logical stream, mono or stereo. */
internal object OpusStream {
    fun decode(
        source: InputStream,
        skipPackets: Long = 0,
        shouldContinue: () -> Boolean = { true },
        consume: (FloatArray, Int) -> Unit
    ) {
        check(NativeAudioEngine.ensureLoaded())
        val input = DataInputStream(source.buffered())
        val header = ByteArray(27)
        val packet = ByteArray(4000)
        val laces = ByteArray(255)
        val decoded = FloatArray(640)
        val mono = FloatArray(320)
        var index = 0
        var discard = skipPackets
        var channels = 0
        var skip = 0
        var handle = 0L
        var stopped = false
        try {
            do {
                if (!shouldContinue()) {
                    stopped = true
                    break
                }
                input.readFully(header)
                require(header.decodeToString(0, 4) == "OggS" && header[4].toInt() == 0)
                require(header[5].toInt() and 1 == 0)
                val count = header[26].toInt() and 255
                input.readFully(laces, 0, count)
                var size = 0
                for (i in 0 until count) {
                    val length = laces[i].toInt() and 255
                    require(size + length <= packet.size)
                    input.readFully(packet, size, length)
                    size += length
                    if (length == 255) continue
                    when (index++) {
                        0 -> {
                            require(size == 19 && packet.decodeToString(0, 8) == "OpusHead")
                            channels = packet[9].toInt()
                            skip = ((packet[10].toInt() and 255) + (packet[11].toInt() and 255) * 256) / 3
                            handle = NativeAudioEngine.nativeDecoderCreate(channels)
                            check(handle != 0L)
                        }
                        1 -> require(size >= 8 && packet.decodeToString(0, 8) == "OpusTags")
                        else -> {
                            if (!shouldContinue()) {
                                stopped = true
                                size = 0
                                break
                            }
                            if (discard > 0) {
                                discard--
                                size = 0
                                continue
                            }
                            check(NativeAudioEngine.nativeDecodePacket(handle, packet, size, decoded) == 320)
                            val offset = minOf(skip, 320)
                            skip -= offset
                            for (j in offset until 320) {
                                mono[j - offset] = if (channels == 1) decoded[j]
                                    else (decoded[2 * j] + decoded[2 * j + 1]) * 0.5f
                            }
                            if (offset < 320) consume(mono, 320 - offset)
                            if (!shouldContinue()) {
                                stopped = true
                                size = 0
                                break
                            }
                        }
                    }
                    size = 0
                }
                if (stopped) break
                require(size == 0)
            } while (header[5].toInt() and 4 == 0)
            require(index > 2 && (stopped || input.read() == -1))
        } finally {
            if (handle != 0L) NativeAudioEngine.nativeDecoderDestroy(handle)
            mono.fill(0f)
            decoded.fill(0f)
            packet.fill(0)
        }
    }
}
