package com.melonhu.echovault.storage

import android.content.Context
import android.os.UserManager
import java.io.File

enum class StorageTier {
    DE_STAGING,
    CE_HOT_VAULT
}

data class StorageTierPaths(
    val tier: StorageTier,
    val configDir: File,
    val audioOutputDir: File
)

/**
 * Enforces Direct Boot DE vs. CE storage isolation.
 * Components running before USER_UNLOCKED must never open CE files.
 */
internal class StorageTierManager(
    private val deRootDir: File,
    private val ceRootDirProvider: () -> File,
    private val isUserUnlockedProvider: () -> Boolean
) {

    fun currentTier(): StorageTier =
        if (isUserUnlockedProvider()) StorageTier.CE_HOT_VAULT else StorageTier.DE_STAGING

    fun resolveActivePaths(): StorageTierPaths {
        return if (isUserUnlockedProvider()) {
            val ceRoot = ceRootDirProvider()
            StorageTierPaths(
                tier = StorageTier.CE_HOT_VAULT,
                configDir = File(deRootDir, "de_files/config"),
                audioOutputDir = File(ceRoot, "ce_files/vault/audio")
            )
        } else {
            StorageTierPaths(
                tier = StorageTier.DE_STAGING,
                configDir = File(deRootDir, "de_files/config"),
                audioOutputDir = File(deRootDir, "de_files/staging")
            )
        }
    }

    fun ensureActiveTierDirectories(): StorageTierPaths {
        val paths = resolveActivePaths()
        paths.configDir.mkdirs()
        paths.audioOutputDir.mkdirs()
        return paths
    }

    /**
     * Atomically migrates finalized pre-unlock .opus staging files into CE hot storage.
     * Safe no-op if the device is still locked.
     */
    fun migrateDeStagingToCeIfUnlocked(): Int {
        if (!isUserUnlockedProvider()) {
            return 0
        }
        val stagingDir = File(deRootDir, "de_files/staging")
        val stagingFiles = stagingDir.listFiles { file ->
            file.isFile && file.name.endsWith(".opus")
        } ?: return 0

        val ceAudioRoot = File(ceRootDirProvider(), "ce_files/vault/audio").apply { mkdirs() }
        var moved = 0
        for (src in stagingFiles) {
            val dateBucket = extractDateBucket(src.name)
            val targetDir = File(ceAudioRoot, dateBucket).apply { mkdirs() }
            val dst = File(targetDir, src.name)
            if (src.renameTo(dst) || (src.copyTo(dst, overwrite = true).let { src.delete() })) {
                moved++
            }
        }
        return moved
    }

    private fun extractDateBucket(fileName: String): String {
        val rawDate = fileName.take(8)
        return if (rawDate.length == 8 && rawDate.all(Char::isDigit)) {
            "${rawDate.substring(0, 4)}-${rawDate.substring(4, 6)}-${rawDate.substring(6, 8)}"
        } else {
            "migrated"
        }
    }

    companion object {
        fun create(context: Context): StorageTierManager {
            val deContext = context.createDeviceProtectedStorageContext()
            val userManager = context.getSystemService(UserManager::class.java)
            return StorageTierManager(
                deRootDir = deContext.filesDir,
                ceRootDirProvider = { context.filesDir },
                isUserUnlockedProvider = { userManager?.isUserUnlocked ?: true }
            )
        }
    }
}
