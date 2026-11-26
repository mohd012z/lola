package com.msa.lola.database

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Portable, authenticated backup envelope. Recovery password is never stored. */
object BackupCipher {
    const val MAX_PLAIN = 8 * 1024 * 1024
    const val MAX_ENVELOPE = MAX_PLAIN + 52
    private val magic = "LOLABK01".toByteArray(Charsets.US_ASCII)
    private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
        require(password.size in 16..256) { "Use a recovery password of 16–256 characters" }
        val spec = PBEKeySpec(password, salt, 600000, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { return SecretKeySpec(bytes, "AES") } finally { bytes.fill(0) }
        } finally { spec.clearPassword() }
    }
    fun seal(plain: ByteArray, password: CharArray): ByteArray {
        require(plain.size <= MAX_PLAIN) { "Backup exceeds 8 MiB" }
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val header = magic + salt + iv
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(header)
        return header + cipher.doFinal(plain)
    }
    fun open(envelope: ByteArray, password: CharArray): ByteArray {
        require(envelope.size in 52..MAX_ENVELOPE && envelope.copyOfRange(0, 8).contentEquals(magic)) { "Invalid backup format" }
        val header = envelope.copyOfRange(0, 36)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, header.copyOfRange(8, 24)), GCMParameterSpec(128, header.copyOfRange(24, 36)))
        cipher.updateAAD(header)
        return cipher.doFinal(envelope, 36, envelope.size - 36)
    }
}
