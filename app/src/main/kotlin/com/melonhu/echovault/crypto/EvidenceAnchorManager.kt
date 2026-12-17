package com.melonhu.echovault.crypto

import com.melonhu.echovault.core.sync.hex
import com.melonhu.echovault.core.sync.sha256
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.tsp.TSPAlgorithms
import org.bouncycastle.tsp.TimeStampRequest
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampResponse
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object EvidenceToken {
    fun request(imprint: ByteArray): ByteArray {
        require(imprint.size == 32)
        val nonce = BigInteger(160, SecureRandom()).setBit(159)
        return TimeStampRequestGenerator().apply { setCertReq(true) }
            .generate(TSPAlgorithms.SHA256, imprint, nonce).encoded
    }

    /** Trust only the exact TSA leaf certificate supplied independently by the owner. Returns genTime epoch ms. */
    fun verify(request: ByteArray, response: ByteArray, imprint: ByteArray, trusted: X509Certificate): Long {
        require(request.size in 1..4096 && response.size in 1..1048576)
        val req = TimeStampRequest(request)
        require(req.messageImprintAlgOID == TSPAlgorithms.SHA256 && req.nonce != null)
        require(MessageDigest.isEqual(req.messageImprintDigest, imprint))
        val reply = TimeStampResponse(response)
        reply.validate(req)
        require(reply.status in 0..1)
        val token = requireNotNull(reply.timeStampToken)
        val info = token.timeStampInfo
        require(info.nonce == req.nonce && MessageDigest.isEqual(info.messageImprintDigest, imprint))
        trusted.checkValidity(info.genTime)
        val eku = trusted.extendedKeyUsage
        require(eku != null && "1.3.6.1.5.5.7.3.8" in eku) { "Missing id-kp-timeStamping EKU" }
        val ku = trusted.keyUsage
        require(ku == null || ku[0] || ku[1]) { "Certificate keyUsage forbids signing" }
        token.validate(JcaSimpleSignerInfoVerifierBuilder().build(trusted))
        return info.genTime.time
    }
}

internal data class EvidenceStatus(
    val sealedSha256Hex: String,
    val audioSha256Hex: String,
    val imprintHex: String,
    val hasRequest: Boolean,
    val hasResponse: Boolean,
    val genTimeMs: Long? = null
)

internal class EvidenceAnchorManager(
    private val storage: StorageTierManager,
    private val store: SqlcipherSegmentStore,
    private val connect: (URI) -> HttpURLConnection = { it.toURL().openConnection() as HttpURLConnection }
) {
    private fun pinned(id: Long): SegmentRecord = checkNotNull(store.findById(id)).also {
        require(it.flags and SegmentRecord.FLAG_PINNED != 0 && it.relativePath.endsWith(".opus.enc"))
    }

    private fun source(row: SegmentRecord): File {
        val root = storage.ceAudioRoot().canonicalFile
        return File(root, row.relativePath).canonicalFile.also {
            require(it.parentFile?.parentFile == root && it.isFile && it.length() == row.sizeBytes)
        }
    }

    private fun digest(input: InputStream, output: OutputStream? = null): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        try {
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return hash.digest()
                hash.update(buffer, 0, n)
                output?.write(buffer, 0, n)
            }
        } finally {
            buffer.fill(0)
        }
    }

    fun status(id: Long): EvidenceStatus? {
        val row = store.findById(id) ?: return null
        val proof = runCatching { store.evidence(row.segmentUuid) }.getOrNull() ?: return null
        val genTime = proof.response?.let {
            runCatching { TimeStampResponse(it).timeStampToken?.timeStampInfo?.genTime?.time }.getOrNull()
        }
        return EvidenceStatus(
            sealedSha256Hex = row.sha256Hex.orEmpty(),
            audioSha256Hex = proof.audio.hex(),
            imprintHex = proof.imprint.hex(),
            hasRequest = proof.request != null,
            hasResponse = proof.response != null,
            genTimeMs = genTime
        )
    }

    private class PreparedEvidence(
        val uuid: String,
        val sealedHex: String,
        val audio: ByteArray,
        val imprint: ByteArray,
        val req: ByteArray
    )

    private fun buildRequest(id: Long): PreparedEvidence {
        val row = pinned(id)
        val file = source(row)
        val sealed = file.inputStream().use { digest(it) }
        val audio = RandomAccessFile(file, "r").use { fd -> storage.keys().audio.open(fd).use { digest(it) } }
        val imprint = sha256(sealed + audio)
        val req = EvidenceToken.request(imprint)
        return PreparedEvidence(row.segmentUuid, sealed.hex(), audio, imprint, req)
    }

    fun prepare(id: Long): ByteArray {
        val built = buildRequest(id)
        storage.withPublicationLock {
            require(pinned(id).segmentUuid == built.uuid)
            store.saveEvidence(built.uuid, built.sealedHex, built.audio, built.req)
        }
        return built.req
    }

    /** Explicit user-initiated HTTPS RFC 3161 submission to an owner-chosen TSA URL. */
    fun submitOnline(id: Long, tsaUrl: String, signer: X509Certificate): Long {
        val uri = URI(tsaUrl.trim())
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null)
        val existing = runCatching { store.evidence(pinned(id).segmentUuid) }.getOrNull()
        check(existing?.response == null) { "Timestamp proof already anchored" }
        val built = buildRequest(id)
        val connection = connect(uri)
        val response = try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/timestamp-query")
            connection.setRequestProperty("Accept", "application/timestamp-reply")
            connection.outputStream.use { it.write(built.req) }
            check(connection.responseCode == 200) { "TSA HTTP ${connection.responseCode}" }
            val ct = connection.contentType?.lowercase()
            require(ct == null || ct.startsWith("application/timestamp-reply")) { "Unexpected TSA Content-Type" }
            connection.inputStream.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    total += n
                    require(total <= 1048576)
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
        val genTime = EvidenceToken.verify(built.req, response, built.imprint, signer)
        storage.withPublicationLock {
            check(pinned(id).segmentUuid == built.uuid)
            store.saveEvidence(built.uuid, built.sealedHex, built.audio, built.req)
            store.saveToken(built.uuid, built.imprint, built.req, response)
        }
        return genTime
    }

    fun accept(id: Long, request: ByteArray?, response: ByteArray, signer: X509Certificate): Long {
        val row = pinned(id)
        val proof = store.evidence(row.segmentUuid)
        val req = request ?: requireNotNull(proof.request) { "Missing stored TSQ request" }
        val genTime = EvidenceToken.verify(req, response, proof.imprint, signer)
        storage.withPublicationLock {
            check(pinned(id).segmentUuid == row.segmentUuid)
            store.saveToken(row.segmentUuid, proof.imprint, req, response)
        }
        return genTime
    }

    /** Explicit user export to a caller-selected stream. Closes the destination. */
    fun export(id: Long, destination: OutputStream, includeDecryptedAudio: Boolean = false) {
        try {
            val row = pinned(id)
            val proof = store.evidence(row.segmentUuid)
            val token = requireNotNull(proof.response)
            val request = requireNotNull(proof.request)
            val file = source(row)
            val preSealed = file.inputStream().use { digest(it) }
            require(sha256(preSealed + proof.audio).contentEquals(proof.imprint))
            if (includeDecryptedAudio) {
                val prePlain = RandomAccessFile(file, "r").use { fd ->
                    storage.keys().audio.open(fd).use { digest(it) }
                }
                require(prePlain.contentEquals(proof.audio))
            }
            ZipOutputStream(destination).use { zip ->
                zip.putNextEntry(ZipEntry("record.opus.enc"))
                val sealed = file.inputStream().use { digest(it, zip) }
                require(sealed.contentEquals(preSealed))
                zip.closeEntry()
                if (includeDecryptedAudio) {
                    zip.putNextEntry(ZipEntry("record.opus"))
                    val plainDigest = RandomAccessFile(file, "r").use { fd ->
                        storage.keys().audio.open(fd).use { digest(it, zip) }
                    }
                    require(plainDigest.contentEquals(proof.audio))
                    zip.closeEntry()
                }
                val manifest = buildString {
                    appendLine("EchoStone RFC 3161 Evidence Bundle v1")
                    appendLine("segment_uuid=${row.segmentUuid}")
                    appendLine("sealed_sha256=${sealed.hex()}")
                    appendLine("audio_sha256=${proof.audio.hex()}")
                    appendLine("imprint_formula=SHA256(raw_bytes(sealed_sha256) || raw_bytes(audio_sha256))")
                    appendLine("imprint_sha256=${proof.imprint.hex()}")
                    appendLine("includes_decrypted_opus=$includeDecryptedAudio")
                }.toByteArray()
                for ((name, bytes) in listOf(
                    "record.tsq" to request,
                    "record.tsr" to token,
                    "audio.sha256" to proof.audio.hex().toByteArray(),
                    "sealed.sha256" to sealed.hex().toByteArray(),
                    "imprint.sha256" to proof.imprint.hex().toByteArray(),
                    "manifest.txt" to manifest
                )) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        } finally {
            runCatching { destination.close() }
        }
    }
}
