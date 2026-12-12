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

    /** Trust only the exact TSA leaf certificate supplied independently by the owner. */
    fun verify(request: ByteArray, response: ByteArray, imprint: ByteArray, trusted: X509Certificate) {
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
        token.validate(JcaSimpleSignerInfoVerifierBuilder().build(trusted))
    }
}

internal class EvidenceAnchorManager(
    private val storage: StorageTierManager,
    private val store: SqlcipherSegmentStore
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

    fun prepare(id: Long): ByteArray {
        val row = pinned(id)
        val file = source(row)
        val sealed = file.inputStream().use { digest(it) }
        val audio = RandomAccessFile(file, "r").use { fd -> storage.keys().audio.open(fd).use { digest(it) } }
        val imprint = sha256(sealed + audio)
        storage.withPublicationLock {
            require(pinned(id).segmentUuid == row.segmentUuid)
            store.saveEvidence(row.segmentUuid, sealed.hex(), audio)
        }
        return EvidenceToken.request(imprint)
    }

    fun accept(id: Long, request: ByteArray, response: ByteArray, signer: X509Certificate) {
        val row = pinned(id)
        val proof = store.evidence(row.segmentUuid)
        EvidenceToken.verify(request, response, proof.imprint, signer)
        storage.withPublicationLock {
            check(pinned(id).segmentUuid == row.segmentUuid)
            store.saveToken(row.segmentUuid, proof.imprint, request, response)
        }
    }

    /** Explicit user export to a caller-selected stream. Closes the destination. */
    fun export(id: Long, destination: OutputStream) {
        val row = pinned(id)
        val proof = store.evidence(row.segmentUuid)
        val token = requireNotNull(proof.response)
        val request = requireNotNull(proof.request)
        ZipOutputStream(destination).use { zip ->
            zip.putNextEntry(ZipEntry("record.opus.enc"))
            val sealed = source(row).inputStream().use { digest(it, zip) }
            require(sha256(sealed + proof.audio).contentEquals(proof.imprint))
            zip.closeEntry()
            for ((name, bytes) in listOf(
                "record.tsq" to request, "record.tsr" to token, "audio.sha256" to proof.audio.hex().toByteArray()
            )) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }
}
