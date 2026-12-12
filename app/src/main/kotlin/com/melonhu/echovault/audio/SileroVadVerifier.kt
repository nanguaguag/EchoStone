package com.melonhu.echovault.audio

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Exact serialized graph required by the native fixed-layout reader. */
internal object SileroVadVerifier {
    private const val SHA256 = "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"

    fun load(unlocked: Boolean, models: () -> File): ByteArray? {
        if (!unlocked) return null
        return try {
            val file = File(models(), "silero_vad.onnx")
            if (!file.isFile || file.length() != 2204103L) return null
            val data = ByteArray(2204103)
            file.inputStream().use { stream ->
                java.io.DataInputStream(stream).readFully(data)
                if (stream.read() != -1) return null
            }
            val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
            data.takeIf { hash == SHA256 }
        } catch (_: IOException) {
            null
        }
    }
}
