package com.melonhu.echovault

import com.melonhu.echovault.crypto.EvidenceToken
import org.bouncycastle.tsp.TimeStampRequest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

class EvidenceAndDuressTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun opensslTimestampRequiresMatchingNonceImprintAndSignature() {
        fun openssl(vararg args: String) {
            val command = listOf("openssl") + args
            val process = ProcessBuilder(command).directory(temp.root).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            assertEquals(output, 0, process.waitFor())
        }
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest("fixture".toByteArray())
        val query = EvidenceToken.request(hash)
        assertArrayEquals(hash, TimeStampRequest(query).messageImprintDigest)
        temp.newFile("request.tsq").writeBytes(query)
        openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", "tsa.key", "-out", "tsa.pem",
            "-days", "1", "-subj", "/CN=Fixture", "-addext", "extendedKeyUsage=critical,timeStamping",
            "-addext", "basicConstraints=critical,CA:false")
        temp.newFile("serial").writeText("01\n")
        temp.newFile("tsa.cnf").writeText("""
            [tsa]
            default_tsa=local
            [local]
            serial=serial
            signer_cert=tsa.pem
            signer_key=tsa.key
            signer_digest=sha256
            default_policy=1.2.3.4
            digests=sha256
            ess_cert_id_alg=sha256
        """.trimIndent())
        openssl("ts", "-reply", "-config", "tsa.cnf", "-queryfile", "request.tsq", "-out", "response.tsr")
        val signer = File(temp.root, "tsa.pem").inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        val response = File(temp.root, "response.tsr").readBytes()
        EvidenceToken.verify(query, response, hash, signer)
        assertThrows(Exception::class.java) { EvidenceToken.verify(EvidenceToken.request(hash), response, hash, signer) }
        assertThrows(Exception::class.java) { EvidenceToken.verify(query, response, ByteArray(32), signer) }
        response[response.lastIndex] = response.last().inc()
        assertThrows(Exception::class.java) { EvidenceToken.verify(query, response, hash, signer) }
    }
}
