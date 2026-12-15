package com.melonhu.echovault.storage

import java.util.UUID

internal data class SegmentRecord(
    val segmentUuid: String = UUID.randomUUID().toString(),
    val relativePath: String,
    val storageTier: StorageTier,
    val sourceType: String,
    val startEpochMs: Long,
    val durationMs: Long,
    val sampleRateHz: Int,
    val channels: Int,
    val sizeBytes: Long,
    val sha256Hex: String? = null,
    val peerNumberHash: String? = null,
    val peerDisplayRedacted: String? = null,
    val foregroundAppPkg: String? = null,
    val btDeviceName: String? = null,
    val wifiSsid: String? = null,
    val cellId: String? = null,
    val latE5: Int? = null,
    val lonE5: Int? = null,
    val coldArchiveKey: String? = null,
    val coldByteOffset: Long? = null,
    val coldByteLength: Long? = null,
    val flags: Int = 0,
    val asrStatus: Int = 0,
    val id: Long = 0
) {
    init {
        val parts = relativePath.split('/')
        val expectedParts = if (storageTier == StorageTier.CE_HOT_VAULT) 2 else 1
        require(parts.size == expectedParts && parts.none { it.isBlank() || it == "." || it == ".." })
        require(!relativePath.contains('\\') && parts.last().isAudioName())
        require(startEpochMs >= 0 && durationMs > 0 && sizeBytes > 0)
        require(sampleRateHz > 0 && channels in 1..2)
    }

    companion object {
        const val FLAG_REDACTED = 64
        const val FLAG_INSPIRATION = 32
        const val FLAG_SLEEP = 16
        const val FLAG_PINNED = 2
        const val FLAG_RAM_FLASHBACK = 8
        const val RETENTION_PROTECTED = FLAG_PINNED or FLAG_RAM_FLASHBACK
    }
}

internal fun String.isAudioName() = endsWith(".opus") || endsWith(".opus.enc")
