package com.melonhu.echovault.storage

import com.melonhu.echovault.crypto.atomicWrite
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.GeneralSecurityException
import java.security.SecureRandom

/** Called under the database initialization lock, including first creation. */
internal class VaultDatabaseKeyProvider(private val storage: StorageTierManager) {
    fun load(existing: Boolean): ByteArray {
        storage.requireCeAvailable()
        val file = File(storage.ceDatabaseDir(), "db.key")
        try {
            val cipher = storage.keys().audio
            if (!file.exists()) {
                if (existing) throw IOException("Missing database key")
                val key = ByteArray(32).also(SecureRandom()::nextBytes)
                try {
                    atomicWrite(file) { cipher.seal(key.inputStream(), key.size.toLong(), it) }
                } finally {
                    key.fill(0)
                }
            }
            return RandomAccessFile(file, "r").use { input ->
                cipher.open(input).use {
                    if (it.length != 32L) throw IOException("Invalid database key")
                    it.readBytes()
                }
            }
        } catch (_: GeneralSecurityException) {
            throw IOException("Database key unavailable")
        }
    }
}
