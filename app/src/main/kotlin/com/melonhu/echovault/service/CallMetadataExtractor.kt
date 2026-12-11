package com.melonhu.echovault.service

import android.telecom.Call
import com.melonhu.echovault.storage.CallDirection
import com.melonhu.echovault.storage.PeerMetadata
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom

internal object CallMetadataExtractor {
    fun extract(details: Call.Details, configDir: File): PeerMetadata {
        val direction = when (details.callDirection) {
            Call.Details.DIRECTION_INCOMING -> CallDirection.IN
            Call.Details.DIRECTION_OUTGOING -> CallDirection.OUT
            else -> CallDirection.UNKNOWN
        }
        val number = details.handle?.takeIf { it.scheme == "tel" }?.schemeSpecificPart
        return redact(number, direction, readOrCreateSalt(configDir))
    }

    fun redact(number: String?, direction: CallDirection, salt: ByteArray): PeerMetadata =
        PeerMetadata.fromNumber(number, direction, salt)

    @Synchronized
    private fun readOrCreateSalt(configDir: File): ByteArray {
        val saltFile = File(configDir, "call-peer-salt")
        if (saltFile.exists()) {
            if (saltFile.length() != SALT_BYTES.toLong()) throw IOException("Invalid peer salt")
            return saltFile.readBytes()
        }
        Files.createDirectories(configDir.toPath())
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val temp = Files.createTempFile(configDir.toPath(), ".peer-salt-", ".part")
        try {
            FileOutputStream(temp.toFile()).use { stream ->
                stream.write(salt)
                stream.fd.sync()
            }
            Files.move(temp, saltFile.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
        return salt
    }

    private const val SALT_BYTES = 32
}
