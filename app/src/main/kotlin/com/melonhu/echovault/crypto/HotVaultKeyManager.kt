package com.melonhu.echovault.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class HotVaultKeyManager(
    private val vault: () -> File,
    private val publicFile: File,
    private val requireAuthentication: Boolean = false
) {
    data class Keys(val audio: ChunkedAesGcmCipher, val privateKey: PrivateKey)

    fun keys(): Keys = synchronized(lock) {
        if (DuressWipeManager.isDuressTripped()) throw IOException("Vault wiped")
        val root = vault() // Always guarded, including cache hits.
        val bundle = File(root, "keys.v1")
        cached?.let { return@synchronized it }
        val master = masterKey(bundle.exists())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (!bundle.exists()) {
            if (publicFile.exists()) throw IOException("Missing CE keys")
            val pair = DeSealingEnvelope.newPair()
            val dek = ByteArray(32).also(SecureRandom()::nextBytes)
            val pubEncoded = pair.public.encoded
            val privEncoded = pair.private.encoded
            val payload = ByteArray(1 + dek.size + pubEncoded.size + privEncoded.size)
            payload[0] = pubEncoded.size.toByte()
            dek.copyInto(payload, 1)
            pubEncoded.copyInto(payload, 1 + dek.size)
            privEncoded.copyInto(payload, 1 + dek.size + pubEncoded.size)
            try {
                cipher.init(Cipher.ENCRYPT_MODE, master)
                atomicWrite(bundle) {
                    it.write(cipher.iv)
                    it.write(cipher.doFinal(payload))
                }
            } finally {
                payload.fill(0)
                privEncoded.fill(0)
                pubEncoded.fill(0)
                dek.fill(0)
            }
        }
        val data = bundle.readBytes()
        if (data.size !in 100..4096) throw IOException("Invalid key bundle")
        val unwrap = Cipher.getInstance("AES/GCM/NoPadding")
        unwrap.init(Cipher.DECRYPT_MODE, master, GCMParameterSpec(128, data, 0, 12))
        val plain = unwrap.doFinal(data, 12, data.size - 12)
        val end = 33 + (plain[0].toInt() and 255)
        val pub = plain.copyOfRange(33, end)
        val privBytes = plain.copyOfRange(end, plain.size)
        try {
            if (!publicFile.exists() || !publicFile.readBytes().contentEquals(pub)) {
                atomicWrite(publicFile) { it.write(pub) }
            }
            val privateKey = KeyFactory.getInstance("EC")
                .generatePrivate(PKCS8EncodedKeySpec(privBytes))
            Keys(ChunkedAesGcmCipher(SecretKeySpec(plain, 1, 32, "AES")), privateKey)
                .also { if (!requireAuthentication) cached = it }
        } finally {
            privBytes.fill(0)
            pub.fill(0)
            plain.fill(0)
        }
    }

    @Suppress("DEPRECATION")
    private fun masterKey(existing: Boolean): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        val key = store.getKey(ALIAS, null) as? SecretKey ?: run {
            if (existing) throw IOException("Missing Keystore key")
            val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            val spec = KeyGenParameterSpec.Builder(ALIAS, purposes)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUnlockedDeviceRequired(true)
                .setUserAuthenticationRequired(requireAuthentication)
                .build()
            KeyGenerator.getInstance("AES", PROVIDER).apply { init(spec) }.generateKey()
        }
        val info = SecretKeyFactory.getInstance("AES", PROVIDER).getKeySpec(key, KeyInfo::class.java) as KeyInfo
        if (!info.isInsideSecureHardware) throw IOException("Hardware Keystore required")
        return key
    }

    companion object {
        private const val PROVIDER = "AndroidKeyStore"
        private const val ALIAS = "vault.master.v1"
        private val lock = Any()
        private var cached: Keys? = null

        fun clearCache() = synchronized(lock) {
            cached = null
        }
    }
}
