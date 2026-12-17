package com.melonhu.echovault.crypto

import android.content.Context
import androidx.work.WorkManager
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.core.ai.ManualAiBatchService
import com.melonhu.echovault.ipc.GuardianControlClient
import com.melonhu.echovault.storage.RecentAudioShredder
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.LauncherDisguiseManager
import com.melonhu.echovault.ui.MemoStore
import com.melonhu.echovault.ui.SlippyTileCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
     * caches, and Android Keystore aliases without blocking the UI thread.
     */
    suspend fun executeDuressWipe(
        context: Context? = null,
        closeMainStore: suspend () -> Unit = {},
        stopGuardian: suspend () -> Boolean? = {
            context?.let { GuardianControlClient(it).call { remote -> remote.stopAndWipeForDuress() } }
        },
        clearKeystore: () -> Unit = ::deleteAndroidKeystoreEntries
    ): Boolean = withContext(Dispatchers.IO) {
        tripDuress()
        var ok = true
        if (context != null) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                wm.cancelAllWork().result.get(5, TimeUnit.SECONDS)
                wm.pruneWork().result.get(5, TimeUnit.SECONDS)
            }.onFailure { ok = false }
            val manualStopped = runCatching {
                ManualAiBatchService.stopAndAwaitForDuress(context)
            }.getOrDefault(false)
            if (!manualStopped) ok = false
            runCatching {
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
        runCatching { SlippyTileCache.clearMemory() }
        runCatching { EchoRuntimeCoordinator.resetForDuress() }
        val ceUnlocked = storage.currentTier() == StorageTier.CE_HOT_VAULT
        if (!ceUnlocked) ok = false

        val lockOk = runCatching {
            storage.withPublicationLock {
                val performLockedWipe: () -> Unit = {
                    storage.withKeyLock {
                        // Crypto-erasure FIRST: destroy Keystore aliases and key/DB material before slow bulk audio wipe.
                        runCatching { clearKeystore() }.onFailure { ok = false }
                        if (ceUnlocked) {
                            val dbDir = storage.ceDatabaseDir()
                            val vaultDir = dbDir.parentFile
                            if (vaultDir != null) {
                                ok = wipeVaultRootEntries(vaultDir, dbDir) && ok
                            }
                            ok = wipeDatabaseDirectory(dbDir) && ok
                        }
                        ok = wipeConfigDirectory(storage.deConfigDir) && ok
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
                }
                if (ceUnlocked) {
                    storage.withDatabaseOpenLock(performLockedWipe)
                } else {
                    performLockedWipe()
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
            context.cacheDir?.let { cache ->
                ok = wipeDirectoryFilesAndEmptyDirs(cache, removeRoot = false) && ok
            }
            deCtx.cacheDir?.let { deCache ->
                ok = wipeDirectoryFilesAndEmptyDirs(deCache, removeRoot = false) && ok
            }
            ok = MemoStore.wipe(context) && ok
            for (name in DE_PREFS) {
                ok = wipeSharedPreferences(deCtx, name) && ok
            }
            if (ceUnlocked) {
                for (name in CE_PREFS) {
                    ok = wipeSharedPreferences(context, name) && ok
                }
            }
            ok = markDuressDecoy(context) && ok
            runCatching { LauncherDisguiseManager.setDisguised(context, true) }
        }
        ok
    }

    private fun wipeVaultRootEntries(vaultDir: File, dbDir: File): Boolean {
        if (!Files.exists(vaultDir.toPath(), LinkOption.NOFOLLOW_LINKS)) return true
        if (Files.isSymbolicLink(vaultDir.toPath())) {
            return runCatching { Files.deleteIfExists(vaultDir.toPath()) }.isSuccess
        }
        var ok = true
        val skipDirs = setOf(dbDir.name, "audio", "cold", "models")
        vaultDir.listFiles()?.forEach { entry ->
            val path = entry.toPath()
            when {
                Files.isSymbolicLink(path) -> {
                    if (runCatching { Files.deleteIfExists(path) }.isFailure) ok = false
                }
                Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) -> {
                    if (entry.name !in skipDirs) {
                        ok = wipeDirectoryFilesAndEmptyDirs(entry, removeRoot = true) && ok
                    }
                }
                Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) -> {
                    if (runCatching { RecentAudioShredder.wipe(entry) }.isFailure) ok = false
                }
            }
        }
        return ok
    }

    private fun wipeDatabaseDirectory(dbDir: File): Boolean {
        if (!Files.exists(dbDir.toPath(), LinkOption.NOFOLLOW_LINKS)) return true
        var ok = true
        dbDir.listFiles()?.forEach { entry ->
            if (entry.name == ".open.lock") return@forEach
            val path = entry.toPath()
            when {
                Files.isSymbolicLink(path) -> {
                    if (runCatching { Files.deleteIfExists(path) }.isFailure) ok = false
                }
                Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) -> {
                    ok = wipeDirectoryFilesAndEmptyDirs(entry, removeRoot = true) && ok
                }
                Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) -> {
                    if (runCatching { RecentAudioShredder.wipe(entry) }.isFailure) ok = false
                }
            }
        }
        return ok
    }

    companion object {
        private const val VERSION = 1
        private const val SALT_BYTES = 16
        private const val HASH_BYTES = 32
        private const val FILE_SIZE = 4 + (SALT_BYTES + HASH_BYTES) * 2
        private const val DURESS_STATE_PREF = "duress_state"
        private const val KEY_DURESS_DECOY = "duress_decoy"
        private val PIN_REGEX = Regex("^[0-9]{4,12}$")
        private val duressTripped = AtomicBoolean(false)

        fun tripDuress() {
            duressTripped.set(true)
        }

        fun isDuressTripped(): Boolean = duressTripped.get()

        internal fun resetTripwireForTest() {
            duressTripped.set(false)
        }

        fun isDuressDecoyActive(context: Context): Boolean = runCatching {
            context.createDeviceProtectedStorageContext()
                .getSharedPreferences(DURESS_STATE_PREF, Context.MODE_PRIVATE)
                .getBoolean(KEY_DURESS_DECOY, false)
        }.getOrDefault(false)

        private fun markDuressDecoy(context: Context): Boolean = runCatching {
            context.createDeviceProtectedStorageContext()
                .getSharedPreferences(DURESS_STATE_PREF, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_DURESS_DECOY, true)
                .commit()
        }.getOrDefault(false)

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
            "vault_lock", "speaker", "kws", "model_prefs", "local_markdown", "v2_metrics",
            "enroll_windows", "transcription_prefs", "model_verify_cache", "guardian_metrics"
        )

        internal fun wipeConfigDirectory(configDir: File): Boolean {
            if (!Files.exists(configDir.toPath(), LinkOption.NOFOLLOW_LINKS)) return true
            var ok = true
            configDir.listFiles()?.forEach { entry ->
                if (entry.name == ".vault.lock" || entry.name == ".keys.lock") return@forEach
                val path = entry.toPath()
                when {
                    Files.isSymbolicLink(path) -> {
                        if (runCatching { Files.deleteIfExists(path) }.isFailure) ok = false
                    }
                    Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) -> {
                        ok = wipeDirectoryFilesAndEmptyDirs(entry, removeRoot = true) && ok
                    }
                    Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) -> {
                        if (runCatching { RecentAudioShredder.wipe(entry) }.isFailure) ok = false
                    }
                }
            }
            return ok
        }

        internal fun wipeSharedPreferences(context: Context, name: String): Boolean {
            val clearOk = runCatching {
                context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            }.getOrDefault(false)
            val deleted = runCatching { context.deleteSharedPreferences(name) }.getOrNull()
            val prefsDir = context.filesDir?.parentFile?.let { File(it, "shared_prefs") }
            val xml = prefsDir?.let { File(it, "$name.xml") }
            val bak = prefsDir?.let { File(it, "$name.xml.bak") }
            val filesGone = (xml == null || !xml.exists()) && (bak == null || !bak.exists())
            return clearOk && filesGone && (deleted == true || xml == null || !xml.exists())
        }

        internal fun wipeDirectoryFilesAndEmptyDirs(root: File, removeRoot: Boolean): Boolean {
            val rootPath = root.toPath()
            if (!Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS)) return true
            if (Files.isSymbolicLink(rootPath)) {
                return if (removeRoot) runCatching { Files.deleteIfExists(rootPath) }.isSuccess else true
            }
            if (!Files.isDirectory(rootPath, LinkOption.NOFOLLOW_LINKS)) {
                return if (Files.isRegularFile(rootPath, LinkOption.NOFOLLOW_LINKS)) {
                    runCatching { RecentAudioShredder.wipe(root) }.isSuccess
                } else {
                    true
                }
            }
            var ok = true
            try {
                Files.newDirectoryStream(rootPath).use { stream ->
                    for (childPath in stream) {
                        when {
                            Files.isSymbolicLink(childPath) -> {
                                if (runCatching { Files.deleteIfExists(childPath) }.isFailure) ok = false
                            }
                            Files.isDirectory(childPath, LinkOption.NOFOLLOW_LINKS) -> {
                                ok = wipeDirectoryFilesAndEmptyDirs(childPath.toFile(), removeRoot = true) && ok
                            }
                            Files.isRegularFile(childPath, LinkOption.NOFOLLOW_LINKS) -> {
                                if (runCatching { RecentAudioShredder.wipe(childPath.toFile()) }.isFailure) ok = false
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                ok = false
            }
            if (removeRoot) {
                runCatching { Files.deleteIfExists(rootPath) }.onFailure { ok = false }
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
