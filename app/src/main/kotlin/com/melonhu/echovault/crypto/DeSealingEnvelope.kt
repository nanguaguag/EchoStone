package com.melonhu.echovault.crypto

import com.melonhu.echovault.core.ports.HotVaultCryptoPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal class DeSealingEnvelope(private val publicFile: File) : HotVaultCryptoPort {
    override suspend fun sealDeSegment(plainPath: String, sealedPath: String): Result<Unit> =
        withContext(Dispatchers.IO) { runCatching { seal(File(plainPath), File(sealedPath)) } }

    fun seal(plain: File, target: File) {
        val recipient = decode(publicFile.readBytes())
        val ephemeral = newPair()
        val salt = ByteArray(32).also(SecureRandom()::nextBytes)
        val encoded = ephemeral.public.encoded
        val cipher = derive(ephemeral.private, recipient, salt, encoded)
        atomicWrite(target) { output ->
            DataOutputStream(output).apply {
                writeInt(MAGIC)
                writeInt(encoded.size)
                write(encoded)
                write(salt)
            }
            plain.inputStream().use { cipher.seal(it, plain.length(), output) }
        }
    }

    fun open(file: RandomAccessFile, privateKey: PrivateKey): ChunkedAesGcmCipher.Reader {
        if (file.readInt() != MAGIC) throw IOException("Invalid DE format")
        val size = file.readInt()
        if (size !in 64..256) throw IOException("Invalid public key length")
        val encoded = ByteArray(size).also(file::readFully)
        val salt = ByteArray(32).also(file::readFully)
        return derive(privateKey, decode(encoded), salt, encoded).open(file, file.filePointer)
    }

    fun unsealToCeEncrypted(source: File, target: File, privateKey: PrivateKey, ce: ChunkedAesGcmCipher) {
        RandomAccessFile(source, "r").use { file ->
            open(file, privateKey).use { reader ->
                atomicWrite(target) { ce.seal(reader, reader.length, it) }
            }
        }
    }

    companion object {
        private const val MAGIC = 0x45564401

        fun newPair() = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()

        private fun decode(encoded: ByteArray) =
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encoded))

        // HKDF-SHA256, one expand block for a 256-bit AES key.
        private fun derive(privateKey: PrivateKey, peer: PublicKey, salt: ByteArray, info: ByteArray):
            ChunkedAesGcmCipher {
            val secret = KeyAgreement.getInstance("ECDH").run {
                init(privateKey)
                doPhase(peer, true)
                generateSecret()
            }
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(salt, mac.algorithm))
            val prk = mac.doFinal(secret)
            secret.fill(0)
            mac.init(SecretKeySpec(prk, mac.algorithm))
            prk.fill(0)
            mac.update("EchoDebug-DE-v1".toByteArray())
            mac.update(info)
            mac.update(1.toByte())
            val okm = mac.doFinal()
            return try {
                ChunkedAesGcmCipher(SecretKeySpec(okm, "AES"))
            } finally {
                okm.fill(0)
            }
        }
    }
}
