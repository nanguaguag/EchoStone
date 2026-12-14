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
        var ok = true
        if (context != null) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                wm.cancelUniqueWork("nightly-asr")
                wm.cancelUniqueWork("cold-sync")
                wm.cancelUniqueWork(com.melonhu.echovault.storage.RetentionCleanerScheduler.UNIQUE_WORK_NAME)
            }.onFailure { ok = false }
            runCatching {
                com.melonhu.echovault.core.ai.ManualAiBatchService.pause(context)
                context.stopService(
                    android.content.Intent(context, com.melonhu.echovault.core.ai.AiInferenceService::class.java)
                )
                val am = context.getSystemService(android.app.ActivityManager::class.java)
                val aiName = "${context.packageName}:ai"
                am?.runningAppProcesses?.filter { it.processName == aiName }?.forEach {
                    android.os.Process.killProcess(it.pid)
                }
            }
            runCatching { com.melonhu.echovault.sos.SosShareProvider.revokeAll() }
        }
        val guardianOk = runCatching { stopGuardian() }.getOrNull()
        if (guardianOk != true) ok = false
        runCatching { closeMainStore() }.onFailure { ok = false }
        HotVaultKeyManager.clearCache()
        val ceUnlocked = storage.currentTier() == StorageTier.CE_HOT_VAULT
        if (!ceUnlocked) ok = false
        val lockOk = runCatching {
            storage.withPublicationLock {
                // Crypto-erasure FIRST: destroy Keystore aliases and key/DB material before slow bulk audio wipe.
                runCatching { clearKeystore() }.onFailure { ok = false }
                if (ceUnlocked) {
                    val dbDir = storage.ceDatabaseDir()
                    val vaultDir = dbDir.parentFile
                    if (vaultDir != null) {
                        for (name in listOf("keys.v1", "cold.pub", "cold.wrap", "cold.config")) {
                            ok = wipeFileIfPresent(File(vaultDir, name)) && ok
                        }
                    }
                    for (name in DB_WIPE_FILES) {
                        ok = wipeFileIfPresent(File(dbDir, name)) && ok
                    }
                    // Wipe temporary/journal/import/purge files left in dbDir.
                    dbDir.listFiles()?.forEach { entry ->
                        if (entry.isFile && (entry.name.startsWith("vault.") || entry.name.startsWith("echovault.") ||
                                entry.name.startsWith(".seal-") || entry.name.startsWith(".privacy-") ||
                                entry.name.startsWith(".purge-"))
                        ) {
                            ok = wipeFileIfPresent(entry) && ok
                        }
                    }
                }
                for (name in DE_SENSITIVE_FILES) {
                    ok = wipeFileIfPresent(File(storage.deConfigDir, name)) && ok
                }
                ok = wipeDirectoryFilesAndEmptyDirs(storage.stagingRoot(), removeRoot = false) && ok
                if (ceUnlocked) {
                    val dbDir = storage.ceDatabaseDir()
                    val vaultDir = dbDir.parentFile
                    ok = wipeDirectoryFilesAndEmptyDirs(storage.ceAudioRoot(), removeRoot = false) && ok
                    if (vaultDir != null) {
                        ok = wipeDirectoryFilesAndEmptyDirs(File(vaultDir, "cold"), removeRoot = false) && ok
                    }
                    ok = wipeDirectoryFilesAndEmptyDirs(storage.ceModelsDir(), removeRoot = false) && ok
                }
            }
        }.isSuccess
        if (!lockOk) ok = false
        if (context != null) {
            runCatching {
                val resolver = context.contentResolver
                resolver.persistedUriPermissions.forEach { perm ->
                    runCatching {
                        val flags = (if (perm.isReadPermission) android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                            (if (perm.isWritePermission) android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                        resolver.releasePersistableUriPermission(perm.uri, flags)
                    }
                }
            }
            val deCtx = context.createDeviceProtectedStorageContext()
            for (name in DE_PREFS) {
                runCatching { deCtx.getSharedPreferences(name, 0).edit().clear().commit() }
            }
            if (ceUnlocked) {
                for (name in CE_PREFS) {
                    runCatching { context.getSharedPreferences(name, 0).edit().clear().commit() }
                }
            }
        }
        ok
    }

    private fun wipeFileIfPresent(file: File): Boolean =
        if (file.isFile) runCatching { RecentAudioShredder.wipe(file) }.isSuccess else true

    companion object {
        private const val VERSION = 1
        private const val SALT_BYTES = 16
        private const val HASH_BYTES = 32
        private const val FILE_SIZE = 4 + (SALT_BYTES + HASH_BYTES) * 2
        private val PIN_REGEX = Regex("^[0-9]{4,12}$")

        internal val DE_SENSITIVE_FILES = listOf("sealing.pub", "call-peer-salt", "scenes", "pin.v1")
        internal val DB_WIPE_FILES = listOf(
            "db.key", "vault.db", "vault.db-journal", "vault.db-wal", "vault.db-shm",
            "vault.import", "vault.import-journal", "echovault.db", "echovault.db-journal",
            "echovault.db-wal", "echovault.db-shm", "privacy.pending"
        )
        internal val DE_PREFS = listOf(
            "echovault_de_boot_prefs", "voip_hooks", "live_kws", "dashcam", "sos",
            "guardian_metrics", "onboarding_prefs"
        )
        internal val CE_PREFS = listOf(
            "vault_lock", "speaker", "kws", "model_prefs", "local_markdown", "v2_metrics"
        )

        internal fun wipeDirectoryFilesAndEmptyDirs(root: File, removeRoot: Boolean): Boolean {
            if (!root.exists()) return true
            var ok = true
            root.walkBottomUp().forEach { entry ->
                if (entry.isFile) {
                    if (runCatching { RecentAudioShredder.wipe(entry) }.isFailure) ok = false
                } else if (entry.isDirectory && (removeRoot || entry != root)) {
                    runCatching { entry.delete() }
                }
            }
            return ok
        }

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
            var firstError: Throwable? = null
            for (alias in listOf("vault.master.v1", "EchoVault.Cold.v1")) {
                runCatching {
                    if (store.containsAlias(alias)) store.deleteEntry(alias)
                }.onFailure { if (firstError == null) firstError = it }
            }
            if (firstError != null) throw firstError
        }
    }
}
