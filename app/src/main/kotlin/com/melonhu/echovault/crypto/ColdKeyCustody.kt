package com.melonhu.echovault.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import com.melonhu.echovault.storage.StorageTierManager
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

internal class ColdKeyCustody(private val storage: StorageTierManager, private val dictionary: List<String>) {
    constructor(storage: StorageTierManager, context: Context) : this(
        storage, context.assets.open("bip39-en.txt").bufferedReader().use { it.readLines() }
    )

    init {
        require(dictionary.size == 2048 && dictionary.distinct().size == 2048)
    }

    private val recipient get() = File(storage.ceDatabaseDir().parentFile, "cold.pub")
    private val wrapped get() = File(storage.ceDatabaseDir().parentFile, "cold.wrap")
    fun recipientKey() = recipient.readBytes().also { require(it.size == 32) }
    fun isEscrowed(): Boolean = wrapped.isFile && wrapped.length() == 60L

    fun generate(): List<String> {
        val bytes = ByteArray(33).also(SecureRandom()::nextBytes)
        bytes[32] = MessageDigest.getInstance("SHA-256").apply { update(bytes, 0, 32) }.digest()[0]
        return try {
            List(24) { word ->
                var index = 0
                for (bit in word * 11 until word * 11 + 11) {
                    index = index * 2 + ((bytes[bit / 8].toInt() ushr (7 - bit % 8)) and 1)
                }
                dictionary[index]
            }
        } finally {
            bytes.fill(0)
        }
    }

    fun enroll(words: List<String>, passphrase: String = "") = derive(words, passphrase) { key ->
        val pub = publicKey(key)
        storage.withPublicationLock {
            if (recipient.exists()) require(recipientKey().contentEquals(pub))
            else {
                check(!wrapped.exists())
                atomicWrite(recipient) { it.write(pub) }
            }
        }
        pub
    }

    fun <T> recover(words: List<String>, passphrase: String = "", use: (ByteArray) -> T): T =
        derive(words, passphrase) {
            require(publicKey(it).contentEquals(recipientKey()))
            use(it)
        }

    private fun <T> derive(words: List<String>, passphrase: String, use: (ByteArray) -> T): T {
        storage.requireCeAvailable()
        require(words.size == 24)
        val bytes = ByteArray(33)
        val phraseChars = words.joinToString(" ").toCharArray()
        val spec = PBEKeySpec(phraseChars, "mnemonic".toByteArray(), 2048, 512)
        val seed = try {
            words.forEachIndexed { i, word ->
                val index = dictionary.indexOf(word)
                require(index >= 0)
                repeat(11) { j ->
                    val bit = i * 11 + j
                    val value = (index ushr (10 - j)) and 1
                    bytes[bit / 8] = (bytes[bit / 8].toInt() * 2 + value).toByte()
                }
            }
            require(MessageDigest.getInstance("SHA-256").apply { update(bytes, 0, 32) }.digest()[0] == bytes[32])
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(spec).encoded
        } finally {
            bytes.fill(0)
            phraseChars.fill('\u0000')
            spec.clearPassword()
        }
        val secret = ByteArray(32)
        try {
            if (passphrase.isEmpty()) {
                val derived = expand(seed, ByteArray(32), "EVCOLD01-X25519".toByteArray())
                derived.copyInto(secret)
                derived.fill(0)
            } else {
                val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                    .withSalt(seed).withMemoryAsKB(65536).withIterations(3).withParallelism(1).build()
                val password = Normalizer.normalize(passphrase, Normalizer.Form.NFKD).toByteArray()
                try {
                    Argon2BytesGenerator().apply { init(params) }.generateBytes(password, secret)
                } finally {
                    password.fill(0)
                    params.clear()
                }
            }
            return use(secret)
        } finally {
            seed.fill(0)
            secret.fill(0)
        }
    }

    private fun generateHardwareKey(): SecretKey {
        val usage = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val spec = KeyGenParameterSpec.Builder(ALIAS, usage).setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true).build()
        return KeyGenerator.getInstance("AES", PROVIDER).apply { init(spec) }.generateKey()
    }

    private fun assertHardwareBacked(secretKey: SecretKey) {
        val info = SecretKeyFactory.getInstance("AES", PROVIDER).getKeySpec(secretKey, KeyInfo::class.java) as KeyInfo
        @Suppress("DEPRECATION")
        check(info.isInsideSecureHardware && info.isUserAuthenticationRequired)
    }

    /** Authenticate this exact cipher via BiometricPrompt.CryptoObject before finishing on I/O. */
    fun prepareEscrow(enroll: Boolean): Cipher = storage.withPublicationLock {
        recipientKey()
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        var key = store.getKey(ALIAS, null) as? SecretKey ?: run {
            check(enroll)
            generateHardwareKey()
        }
        assertHardwareBacked(key)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (enroll) {
            try {
                cipher.init(Cipher.ENCRYPT_MODE, key)
            } catch (_: java.security.InvalidKeyException) {
                store.deleteEntry(ALIAS)
                key = generateHardwareKey()
                assertHardwareBacked(key)
                cipher.init(Cipher.ENCRYPT_MODE, key)
            }
        } else {
            check(wrapped.isFile && wrapped.length() == 60L)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, wrapped.readBytes(), 0, 12))
        }
        // Do NOT call updateAAD before BiometricPrompt authentication; KeyMint rejects updateAAD without auth token.
        cipher
    }

    fun finishEnrollment(cipher: Cipher, words: List<String>, passphrase: String = "") =
        recover(words, passphrase) { secret ->
            cipher.updateAAD(recipientKey())
            val data = cipher.iv + cipher.doFinal(secret)
            require(data.size == 60)
            storage.withPublicationLock { atomicWrite(wrapped) { it.write(data) } }
        }

    fun clearEscrow(): Boolean = storage.withPublicationLock {
        runCatching {
            val ks = KeyStore.getInstance(PROVIDER).apply { load(null) }
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        }
        !wrapped.exists() || wrapped.delete()
    }

    fun <T> unlock(cipher: Cipher, use: (ByteArray) -> T): T {
        check(wrapped.isFile && wrapped.length() == 60L)
        val data = wrapped.readBytes()
        val pub = recipientKey()
        cipher.updateAAD(pub)
        val key = cipher.doFinal(data, 12, 48)
        try {
            require(publicKey(key).contentEquals(pub))
            return use(key)
        } finally {
            key.fill(0)
        }
    }

    companion object {
        private const val PROVIDER = "AndroidKeyStore"
        private const val ALIAS = "EchoVault.Cold.v1"
    }
}
