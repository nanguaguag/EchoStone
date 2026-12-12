package com.melonhu.echovault.storage

import android.content.Context
import java.io.File
import java.io.IOException

/** Routes finalized segment metadata to the matching tier on the caller's I/O worker. */
internal class SegmentIndex(
    private val storage: StorageTierManager,
    private val store: SegmentStore
) : AutoCloseable {
    fun persist(audioFile: File, record: SegmentRecord) {
        when (record.storageTier) {
            StorageTier.DE_STAGING -> SegmentSidecar.write(audioFile, record)
            StorageTier.CE_HOT_VAULT -> {
                storage.requireCeAvailable()
                store.insert(record)
            }
        }
    }

    fun migrateStaging(): List<File> = storage.migrateDeStagingToCeIfUnlocked { source, target ->
        val record = SegmentSidecar.read(source)
        if (record != null) {
            if (record.storageTier != StorageTier.DE_STAGING) throw IOException("Invalid staging tier")
            if (record.sizeBytes != source.length()) throw IOException("Segment metadata size mismatch")
            val relativePath = "${target.parentFile?.name}/${target.name}"
            if (!store.markTierMigrated(record.segmentUuid, relativePath, target.length())) {
                store.insert(record.copy(
                    relativePath = relativePath, storageTier = StorageTier.CE_HOT_VAULT, sizeBytes = target.length()
                ))
            }
        }
    }

    override fun close() = store.close()

    companion object {
        fun open(context: Context, storage: StorageTierManager): SegmentIndex =
            SegmentIndex(storage, SqlcipherSegmentStore(context, storage))
    }
}
