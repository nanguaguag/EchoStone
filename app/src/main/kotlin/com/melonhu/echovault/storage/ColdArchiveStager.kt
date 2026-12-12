package com.melonhu.echovault.storage

import com.melonhu.echovault.crypto.ColdArchiveFormat
import com.melonhu.echovault.crypto.ColdKeyCustody
import com.melonhu.echovault.crypto.atomicWrite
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
    fun stage(day: LocalDate, cutoff: Long, checkpoint: () -> Unit): File? {
        checkpoint()
        val root = storage.ceAudioRoot()
        val files = store.queryExpired(cutoff).filter {
            it.coldArchiveKey == null && it.relativePath.startsWith("$day/") && it.relativePath.endsWith(".opus.enc")
        }.associate {
            val source = File(root, it.relativePath)
            require(source.isFile && source.length() == it.sizeBytes)
            UUID.fromString(it.segmentUuid) to source
        }
        if (files.isEmpty()) return null
        val target = File(root.parentFile, "cold/$day-${UUID.randomUUID()}.cold")
        val digest = MessageDigest.getInstance("SHA-256")
        lateinit var manifest: ColdArchiveFormat.Manifest
        atomicWrite(target) { output ->
            manifest = ColdArchiveFormat.pack(
                custody.recipientKey(), files, storage.keys().audio, DigestOutputStream(output, digest), checkpoint
            )
        }
        try {
            checkpoint()
            store.stageArchive(target.name, manifest, digest.digest(), cutoff)
        } catch (error: Exception) {
            target.delete()
            throw error
        }
        return target
    }
}
