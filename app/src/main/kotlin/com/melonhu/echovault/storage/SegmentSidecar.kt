package com.melonhu.echovault.storage

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/** Versioned, app-private metadata for staging and retrying a finalized segment. */
internal object SegmentSidecar {
    private const val VERSION = "1"
    private const val MAX_BYTES = 16384L

    fun pathFor(audioFile: File): File = File(audioFile.parentFile, "${audioFile.name}.meta")

    fun write(audioFile: File, record: SegmentRecord) {
        require(audioFile.name.isAudioName())
        val staging = record.storageTier == StorageTier.DE_STAGING
        require(!staging || record.relativePath == audioFile.name)
        val destination = pathFor(audioFile).toPath()
        val temp = Files.createTempFile(destination.parent, ".echovault-meta-", ".part")
        try {
            FileOutputStream(temp.toFile()).use { stream ->
                record.toProperties().store(stream, null)
                stream.fd.sync()
            }
            if (Files.size(temp) > MAX_BYTES) throw IOException("Segment metadata exceeds size limit")
            Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun read(audioFile: File): SegmentRecord? {
        val sidecar = pathFor(audioFile)
        if (!sidecar.exists()) return null
        if (sidecar.length() !in 1..MAX_BYTES) throw IOException("Invalid segment sidecar size")
        try {
            val values = Properties()
            sidecar.inputStream().use(values::load)
            fun field(name: String): String = requireNotNull(values.getProperty(name))
            require(field("version") == VERSION)
            val tier = values.getProperty("tier")?.let(StorageTier::valueOf) ?: StorageTier.DE_STAGING
            require(tier != StorageTier.DE_STAGING || field("path") == audioFile.name)
            return SegmentRecord(
                segmentUuid = field("uuid"),
                relativePath = field("path"),
                storageTier = tier,
                sourceType = field("source"),
                startEpochMs = field("start").toLong(),
                durationMs = field("duration").toLong(),
                sampleRateHz = field("rate").toInt(),
                channels = field("channels").toInt(),
                sizeBytes = field("bytes").toLong(),
                sha256Hex = values.getProperty("sha256"),
                peerNumberHash = values.getProperty("peer_hash"),
                peerDisplayRedacted = values.getProperty("peer_display"),
                foregroundAppPkg = values.getProperty("foreground"),
                btDeviceName = values.getProperty("bt"),
                wifiSsid = values.getProperty("wifi"),
                cellId = values.getProperty("cell"),
                latE5 = values.getProperty("lat_e5")?.toIntOrNull(),
                lonE5 = values.getProperty("lon_e5")?.toIntOrNull(),
                coldArchiveKey = values.getProperty("cold_key"),
                coldByteOffset = values.getProperty("cold_offset")?.toLong(),
                coldByteLength = values.getProperty("cold_bytes")?.toLong(),
                flags = field("flags").toInt(),
                asrStatus = field("asr").toInt()
            )
        } catch (error: IllegalArgumentException) {
            throw IOException("Invalid segment sidecar", error)
        }
    }

    private fun SegmentRecord.toProperties(): Properties = Properties().apply {
        setProperty("version", VERSION)
        setProperty("uuid", segmentUuid)
        setProperty("path", relativePath)
        setProperty("tier", storageTier.name)
        setProperty("source", sourceType)
        setProperty("start", startEpochMs.toString())
        setProperty("duration", durationMs.toString())
        setProperty("rate", sampleRateHz.toString())
        setProperty("channels", channels.toString())
        setProperty("bytes", sizeBytes.toString())
        setProperty("flags", flags.toString())
        setProperty("asr", asrStatus.toString())
        sha256Hex?.let { setProperty("sha256", it) }
        peerNumberHash?.let { setProperty("peer_hash", it) }
        peerDisplayRedacted?.let { setProperty("peer_display", it) }
        foregroundAppPkg?.let { setProperty("foreground", it) }
        btDeviceName?.let { setProperty("bt", it) }
        wifiSsid?.let { setProperty("wifi", it) }
        cellId?.let { setProperty("cell", it) }
        latE5?.let { setProperty("lat_e5", it.toString()) }
        lonE5?.let { setProperty("lon_e5", it.toString()) }
        coldArchiveKey?.let { setProperty("cold_key", it) }
        coldByteOffset?.let { setProperty("cold_offset", it.toString()) }
        coldByteLength?.let { setProperty("cold_bytes", it.toString()) }
    }
}
