package com.melonhu.echovault.storage

import java.security.MessageDigest

internal enum class CallDirection { IN, OUT, UNKNOWN }

internal data class PeerMetadata(val numberHash: String?, val displayRedacted: String) {
    companion object {
        fun fromNumber(number: String?, direction: CallDirection, salt: ByteArray): PeerMetadata {
            require(salt.size >= 16)
            val digits = number.orEmpty().mapNotNull { char ->
                Character.digit(char, 10).takeIf { it >= 0 }
            }.joinToString(separator = "")
            val hash = digits.takeIf(String::isNotEmpty)?.let {
                MessageDigest.getInstance("SHA-256").apply { update(salt) }.digest(it.toByteArray(Charsets.US_ASCII))
                    .joinToString(separator = "") { byte -> "%02x".format(byte) }
            }
            return PeerMetadata(hash, "${direction.name} ••••")
        }
    }
}
