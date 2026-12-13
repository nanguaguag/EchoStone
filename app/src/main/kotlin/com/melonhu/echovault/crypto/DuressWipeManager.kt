package com.melonhu.echovault.crypto

import android.content.Context
import androidx.work.WorkManager
import com.melonhu.echovault.ipc.GuardianControlClient
import com.melonhu.echovault.storage.RecentAudioShredder
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom

internal enum class PinCheckResult {
    UNCONFIGURED,
    NORMAL,
    DURESS,
    INVALID
}

/**
 * Manages salted Argon2id normal/duress PIN hashes (never storing plaintext PINs)
 * and executes full multi-process vault key + index + audio teardown on duress entry.
 */
internal class DuressWipeManager(
    private val storage: StorageTierManager,
    private val random: SecureRandom = SecureRandom()
) {
    private val pinFile get() = File(storage.deConfigDir, "pin.v1")

    fun isConfigured(): Boolean = pinFile.isFile && pinFile.length() == FILE_SIZE.toLong()

    fun configurePins(normalPin: String, duressPin: String) {
        validatePin(normalPin)
        validatePin(duressPin)
        require(normalPin != duressPin) { "Normal PIN and duress PIN must differ" }
        val normalSalt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val duressSalt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val normalHash = hashPin(normalPin, normalSalt)
        val duressHash = hashPin(duressPin, duressSalt)
        try {
            atomicWrite(pinFile) { out ->
                val data = DataOutputStream(out)
                data.writeInt(VERSION)
                data.write(normalSalt)
                data.write(normalHash)
                data.write(duressSalt)
                data.write(duressHash)
                data.flush()
            }
        } finally {
            normalSalt.fill(0)
            duressSalt.fill(0)
            normalHash.fill(0)
            duressHash.fill(0)
        }
    }

    fun clearPins() {
        if (pinFile.isFile) runCatching { RecentAudioShredder.wipe(pinFile) }
    }

    fun verifyPin(candidate: String): PinCheckResult {
        if (!isConfigured()) return PinCheckResult.UNCONFIGURED
        if (!PIN_REGEX.matches(candidate)) return PinCheckResult.INVALID
        val normalSalt = ByteArray(SALT_BYTES)
        val normalHash = ByteArray(HASH_BYTES)
        val duressSalt = ByteArray(SALT_BYTES)
        val duressHash = ByteArray(HASH_BYTES)
        try {
            pinFile.inputStream().buffered().use { stream ->
                val data = DataInputStream(stream)
                if (data.readInt() != VERSION) return PinCheckResult.INVALID
                data.readFully(normalSalt)
                data.readFully(normalHash)
                data.readFully(duressSalt)
                data.readFully(duressHash)
            }
            val tryNormal = hashPin(candidate, normalSalt)
            val tryDuress = hashPin(candidate, duressSalt)
            return try {
                val matchesNormal = MessageDigest.isEqual(tryNormal, normalHash)
                val matchesDuress = MessageDigest.isEqual(tryDuress, duressHash)
                when {
                    matchesDuress -> PinCheckResult.DURESS
                    matchesNormal -> PinCheckResult.NORMAL
                    else -> PinCheckResult.INVALID
                }
            } finally {
                tryNormal.fill(0)
                tryDuress.fill(0)
            }
        } catch (_: Exception) {
            return PinCheckResult.INVALID
        } finally {
            normalSalt.fill(0)
            normalHash.fill(0)
            duressSalt.fill(0)
            duressHash.fill(0)
        }
    }

    /**
     * Tears down CE vault keys, SQLCipher DB, hot/staged encrypted audio, cold custody files,
     * and Android Keystore aliases without blocking the UI thread.
     */
    suspend fun executeDuressWipe(
        context: Context? = null,
        closeMainStore: () -> Unit = {},
        stopGuardian: suspend () -> Boolean? = {
            context?.let { GuardianControlClient(it).call { remote -> remote.stopAndWipeForDuress() } }
        },
        clearKeystore: () -> Unit = ::deleteAndroidKeystoreEntries
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (context != null) {
                runCatching {
                    val wm = WorkManager.getInstance(context)
                    wm.cancelUniqueWork("nightly-asr")
                    wm.cancelUniqueWork("cold-sync")
                    wm.cancelUniqueWork("echovault_retention_cleaner")
                }
            }
            runCatching { stopGuardian() }
            runCatching { closeMainStore() }
            HotVaultKeyManager.clearCache()
            storage.withPublicationLock {
                wipeDirectory(storage.stagingRoot())
                wipeFileIfPresent(File(storage.deConfigDir, "sealing.pub"))
                if (storage.currentTier() == StorageTier.CE_HOT_VAULT) {
                    val dbDir = storage.ceDatabaseDir()
                    val vaultDir = dbDir.parentFile
                    wipeDirectory(storage.ceAudioRoot())
                    if (vaultDir != null) {
                        wipeDirectory(File(vaultDir, "cold"))
                        for (name in listOf("keys.v1", "cold.pub", "cold.wrap", "cold.config")) {
                            wipeFileIfPresent(File(vaultDir, name))
                        }
                    }
                    for (name in listOf(
                        "db.key", "vault.db", "vault.db-journal", "vault.db-wal", "vault.db-shm",
                        "vault.import", "echovault.db", "echovault.db-journal", "privacy.pending"
                    )) {
                        wipeFileIfPresent(File(dbDir, name))
                    }
                }
                runCatching { clearKeystore() }
            }
            true
        }.getOrDefault(false)
    }

    private fun wipeFileIfPresent(file: File) {
        if (file.isFile) runCatching { RecentAudioShredder.wipe(file) }
    }

    private fun wipeDirectory(root: File) {
        if (!root.exists()) return
        root.walkBottomUp().forEach { entry ->
            if (entry.isFile) runCatching { RecentAudioShredder.wipe(entry) }
        }
    }

    companion object {
        private const val VERSION = 1
        private const val SALT_BYTES = 16
        private const val HASH_BYTES = 32
        private const val FILE_SIZE = 4 + (SALT_BYTES + HASH_BYTES) * 2
        private val PIN_REGEX = Regex("^[0-9]{4,12}$")

        fun validatePin(pin: String) {
            require(PIN_REGEX.matches(pin)) { "PIN must be 4 to 12 digits" }
        }

        internal fun hashPin(pin: String, salt: ByteArray): ByteArray {
            val password = pin.toByteArray(Charsets.UTF_8)
            val output = ByteArray(HASH_BYTES)
            val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withSalt(salt)
                .withMemoryAsKB(16384)
                .withIterations(2)
                .withParallelism(1)
                .build()
            return try {
                Argon2BytesGenerator().apply { init(params) }.generateBytes(password, output)
                output
            } finally {
                password.fill(0)
                params.clear()
            }
        }

        fun deleteAndroidKeystoreEntries() {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            for (alias in listOf("vault.master.v1", "EchoVault.Cold.v1")) {
                if (store.containsAlias(alias)) store.deleteEntry(alias)
            }
        }
    }
}
