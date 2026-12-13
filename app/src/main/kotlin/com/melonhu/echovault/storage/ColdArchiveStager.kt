package com.melonhu.echovault.storage

import com.melonhu.echovault.crypto.ColdArchiveFormat
import com.melonhu.echovault.crypto.ColdKeyCustody
import com.melonhu.echovault.crypto.atomicWrite
import com.melonhu.echovault.core.sync.hex
import com.melonhu.echovault.core.sync.sha256
import java.io.File
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID

/** Local preparation only. Never hold the publication lock during bulk encryption. */
internal class ColdArchiveStager(
    private val storage: StorageTierManager,
    private val store: SqlcipherSegmentStore,
    private val custody: ColdKeyCustody
) {
    fun stage(day: LocalDate, cutoff: Long, checkpoint: () -> Unit): String? {
        checkpoint()
        val root = storage.ceAudioRoot()
        sweepOrphans(root.parentFile)
        val files = buildMap {
            for (row in store.queryExpired(cutoff)) {
                if (row.coldArchiveKey != null || !row.relativePath.startsWith("$day/") ||
                    !row.relativePath.endsWith(".opus.enc")
                ) continue
                val source = File(root, row.relativePath)
                if (source.isFile && source.length() == row.sizeBytes) {
                    put(UUID.fromString(row.segmentUuid), source)
                }
            }
        }
        if (files.isEmpty()) return null
        val salt = ByteArray(32).also(java.security.SecureRandom()::nextBytes)
        val key = "${day.year}/${sha256(salt + day.toString().toByteArray()).hex()}.agebin"
        val target = File(root.parentFile, "cold/$key")
        val digest = MessageDigest.getInstance("SHA-256")
        lateinit var manifest: ColdArchiveFormat.Manifest
        atomicWrite(target) { output ->
            manifest = ColdArchiveFormat.pack(
                custody.recipientKey(), files, storage.keys().audio, DigestOutputStream(output, digest), checkpoint
            )
        }
        try {
            checkpoint()
            store.stageArchive(key, manifest, digest.digest(), cutoff)
        } catch (error: Exception) {
            target.delete()
            throw error
        }
        return key
    }

    private fun sweepOrphans(vaultDir: File?) {
        val coldDir = File(vaultDir ?: return, "cold")
        if (!coldDir.isDirectory) return
        val live = store.pendingArchiveKeys()
        coldDir.walkTopDown().filter { it.isFile && it.name.endsWith(".agebin") }.forEach { candidate ->
            val rel = candidate.relativeTo(coldDir).invariantSeparatorsPath
            if (rel !in live) candidate.delete()
        }
    }
}
