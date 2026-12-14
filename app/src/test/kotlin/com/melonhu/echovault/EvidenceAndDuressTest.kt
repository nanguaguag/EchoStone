package com.melonhu.echovault

import com.melonhu.echovault.crypto.DuressWipeManager
import com.melonhu.echovault.crypto.EvidenceToken
import com.melonhu.echovault.crypto.PinCheckResult
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.test.runTest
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
        val genTime = EvidenceToken.verify(query, response, hash, signer)
        assertTrue(genTime > 0L)
        assertThrows(Exception::class.java) { EvidenceToken.verify(EvidenceToken.request(hash), response, hash, signer) }
        assertThrows(Exception::class.java) { EvidenceToken.verify(query, response, ByteArray(32), signer) }
        response[response.lastIndex] = response.last().inc()
        assertThrows(Exception::class.java) { EvidenceToken.verify(query, response, hash, signer) }
        // Certificate lacking id-kp-timeStamping EKU must be rejected.
        val goodResp = File(temp.root, "response.tsr").readBytes()
        openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", "noeku.key", "-out", "noeku.pem",
            "-days", "1", "-subj", "/CN=NoEku", "-addext", "basicConstraints=critical,CA:false")
        val noEkuCert = File(temp.root, "noeku.pem").inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        assertThrows(Exception::class.java) { EvidenceToken.verify(query, goodResp, hash, noEkuCert) }
    }

    @Test
    fun duressPinNonCollisionAndFullCeVaultTeardown() = runTest {
        val de = temp.newFolder("de")
        val ce = temp.newFolder("ce")
        val storage = StorageTierManager(de, { ce }, { true })
        storage.ensureActiveTierDirectories()
        val manager = DuressWipeManager(storage)
        assertFalse(manager.isConfigured())
        assertEquals(PinCheckResult.UNCONFIGURED, manager.verifyPin("1234"))

        // Reject colliding or malformed PINs.
        assertThrows(IllegalArgumentException::class.java) { manager.configurePins("1234", "1234") }
        assertThrows(IllegalArgumentException::class.java) { manager.configurePins("12", "5678") }
        assertThrows(IllegalArgumentException::class.java) { manager.configurePins("abcd", "5678") }

        manager.configurePins("246810", "999999")
        assertTrue(manager.isConfigured())
        val pinFile = File(storage.deConfigDir, "pin.v1")
        val raw = pinFile.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("246810"))
        assertFalse(raw.contains("999999"))
        assertEquals(PinCheckResult.NORMAL, manager.verifyPin("246810"))
        assertEquals(PinCheckResult.DURESS, manager.verifyPin("999999"))
        assertEquals(PinCheckResult.INVALID, manager.verifyPin("000000"))

        // Populate sensitive CE & DE files to confirm full teardown.
        val dbDir = storage.ceDatabaseDir().apply { mkdirs() }
        val vaultDir = requireNotNull(dbDir.parentFile)
        val audioDir = File(storage.ceAudioRoot(), "2026-12-13").apply { mkdirs() }
        val coldDir = File(vaultDir, "cold/2026").apply { mkdirs() }
        val stagingDir = storage.stagingRoot().apply { mkdirs() }
        val sensitive = listOf(
            File(vaultDir, "keys.v1"),
            File(vaultDir, "cold.pub"),
            File(vaultDir, "cold.wrap"),
            File(vaultDir, "cold.config"),
            File(dbDir, "db.key"),
            File(dbDir, "vault.db"),
            File(dbDir, "vault.db-journal"),
            File(dbDir, "vault.import-journal"),
            File(dbDir, "privacy.pending"),
            File(dbDir, "echovault.db-wal"),
            File(audioDir, "120000_000_amb_0001.opus.enc"),
            File(coldDir, "archive.agebin"),
            File(storage.deConfigDir, "sealing.pub"),
            File(storage.deConfigDir, "call-peer-salt"),
            File(storage.deConfigDir, "scenes"),
            File(storage.deConfigDir, "pin.v1"),
            File(stagingDir, "20261213_120000_000_amb_0001.opus.enc")
        )
        sensitive.forEach { it.writeBytes(ByteArray(256) { 0x5A }) }

        var storeClosed = false
        var guardianStopped = false
        var keystoreCleared = false
        val events = mutableListOf<String>()
        val ok = manager.executeDuressWipe(
            context = null,
            closeMainStore = { storeClosed = true; events.add("close") },
            stopGuardian = { guardianStopped = true; events.add("guardian"); true },
            clearKeystore = {
                keystoreCleared = true
                // Keys/DB must be erased BEFORE audio bulk wipe finishes (keystore runs first).
                assertTrue(File(audioDir, "120000_000_amb_0001.opus.enc").exists())
                events.add("keystore")
            }
        )
        assertTrue(ok)
        assertTrue(storeClosed)
        assertTrue(guardianStopped)
        assertTrue(keystoreCleared)
        assertEquals(listOf("guardian", "close", "keystore"), events)
        assertEquals("echovault-retention", com.melonhu.echovault.storage.RetentionCleanerScheduler.UNIQUE_WORK_NAME)
        for (file in sensitive) {
            assertFalse("Expected wiped: ${file.name}", file.exists())
        }
        assertFalse("Empty date directory should be removed", audioDir.exists())

        // Locked (DE_STAGING) duress wipe must report incomplete CE cleanup (false).
        val lockedStorage = StorageTierManager(de, { ce }, { false })
        assertFalse(DuressWipeManager(lockedStorage).executeDuressWipe(
            context = null, closeMainStore = {}, stopGuardian = { true }, clearKeystore = {}
        ))
    }

    @Test
    fun stopLockSuppressorExpiresAndClears() {
        var now = 1_000L
        val suppressor = com.melonhu.echovault.ui.StopLockSuppressor(ttlMs = 5_000L, clock = { now })
        assertFalse(suppressor.consume())
        suppressor.suppress()
        now = 5_999L
        assertTrue(suppressor.consume())
        assertFalse(suppressor.consume())
        suppressor.suppress()
        now = 12_000L
        assertFalse(suppressor.consume())
        suppressor.suppress()
        suppressor.clear()
        assertFalse(suppressor.consume())
    }
}
