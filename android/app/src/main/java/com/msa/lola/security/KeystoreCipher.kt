package com.msa.lola.security

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.IvParameterSpec

/**
 * P19B — AES-GCM credential envelope.
 *
 * One master key, generated once, reused for every credential. Each encryption
 * uses a FRESH random 12-byte IV (GCM must never reuse IV+key); the stored
 * envelope is `version || iv || ciphertext` (ciphertext already carries the
 * 128-bit GCM auth tag).
 *
 * Key material lives behind the [KeystoreKeyProvider] seam: on-device it is a
 * non-exportable Android Keystore key ("lola.credential.master"); on the JVM
 * unit-test path it is a random key backed by the platform, so the envelope
 * math (round-trip, IV freshness, tamper detection) is testable without an
 * Android runtime. The provider is injectable for instrumentation tests.
 */
interface KeystoreKeyProvider {
    fun masterKey(): SecretKey

    /**
     * P48: true when the master key lives in the Android KeyStore. The
     * keystore-backed AES-GCM cipher has a STRICTER init contract than the JVM
     * one (no caller-provided IV on encrypt; GCMParameterSpec required on
     * decrypt), so [KeystoreCipher] dispatches on this instead of sniffing the
     * provider name off the returned Cipher.
     */
    val keystoreBacked: Boolean
        get() = false
}

fun interface CipherFactory {
    fun cipher(mode: Int, key: SecretKey, spec: javax.crypto.spec.IvParameterSpec): Cipher
}

class KeystoreCipher(
    private val keyProvider: KeystoreKeyProvider,
    private val cipherFactory: CipherFactory = CipherFactory { m, k, s ->
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            // P48 (real-Keystore GCM contract): the Android KeyStore AES-GCM
            // cipher is stricter than the JVM one on both axes:
            //   1. it only accepts GCMParameterSpec, not the bare IvParameterSpec
            //   2. on ENCRYPT it rejects a caller-provided IV ("Caller-provided
            //      IV not permitted") — the key store must generate it so
            //      freshness is guaranteed. You read it back with getIv().
            // On DECRYPT the caller-provided IV is permitted (required, in fact —
            // that's the stored IV). The JVM AES/GCM/NoPadding cipher tolerates
            // both, so P19B's InMemoryKeyProvider unit tests never saw this.
            //
            // Dispatch on the KEY PROVIDER's keystoreBacked flag (explicit,
            // stable), not on the cipher's provider name.
            val keystore = keyProvider.keystoreBacked
            when {
                keystore && m == Cipher.ENCRYPT_MODE -> {
                    // No parameterSpec: let the key store generate a fresh 12-byte IV.
                    init(m, k)
                }
                keystore -> {
                    // decrypt: use the envelope's IV.
                    init(m, k, javax.crypto.spec.GCMParameterSpec(GCM_TAG_BITS, s.iv))
                }
                else -> {
                    // JVM / InMemoryKeyProvider: GCMParameterSpec on both modes
                    // produces the same envelope bytes as before (P19B format).
                    init(m, k, javax.crypto.spec.GCMParameterSpec(GCM_TAG_BITS, s.iv))
                }
            }
        }
    },
    private val random: SecureRandom = SecureRandom(),
) {
    companion object {
        const val ENVELOPE_VERSION = 1
        const val IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val KEY_ALIAS = "lola.credential.master"
    }

    private fun iv(): ByteArray {
        val b = ByteArray(IV_BYTES)
        random.nextBytes(b)
        return b
    }

    fun encrypt(plaintext: ByteArray): ByteArray {
        val key = keyProvider.masterKey()
        val ivBytes = iv()
        val cipher = cipherFactory.cipher(Cipher.ENCRYPT_MODE, key, javax.crypto.spec.IvParameterSpec(ivBytes))
        val out = cipher.doFinal(plaintext)
        // P48: the Android KeyStore cipher GENERATES its own IV on encrypt
        // (caller-provided IV is not permitted), so the stored IV must be the
        // cipher's actual IV (cipher.iv), not the one we passed in. The JVM
        // cipher uses the passed IV, so cipher.iv == ivBytes there — one
        // expression is correct for both paths. Guard the 12-byte size so a
        // misbehaving provider can never corrupt the envelope layout, and fall
        // back to the generated IV if a provider doesn't expose getIv().
        val storedIv = try {
            val ci = cipher.iv
            if (ci.size == IV_BYTES) ci else ivBytes
        } catch (e: GeneralSecurityException) {
            ivBytes
        }
        require(storedIv.size == IV_BYTES) { "unexpected IV size ${storedIv.size}" }
        return ByteArray(1 + IV_BYTES + out.size).also { env ->
            env[0] = ENVELOPE_VERSION.toByte()
            System.arraycopy(storedIv, 0, env, 1, IV_BYTES)
            System.arraycopy(out, 0, env, 1 + IV_BYTES, out.size)
        }
    }

    /** Decryption failure (tamper / wrong key / bad envelope) is a [CipherEnvelopeException], never a partial plaintext. */
    fun decrypt(envelope: ByteArray): ByteArray {
        require(envelope.size > 1 + IV_BYTES + GCM_TAG_BITS / 8) { "envelope too short" }
        require(envelope[0].toInt() == ENVELOPE_VERSION) { "unknown envelope version" }
        val ivBytes = envelope.copyOfRange(1, 1 + IV_BYTES)
        val body = envelope.copyOfRange(1 + IV_BYTES, envelope.size)
        return try {
            val cipher = cipherFactory.cipher(Cipher.DECRYPT_MODE, keyProvider.masterKey(), javax.crypto.spec.IvParameterSpec(ivBytes))
            cipher.doFinal(body)
        } catch (e: GeneralSecurityException) {
            throw CipherEnvelopeException("envelope failed authentication", e)
        }
    }

    class CipherEnvelopeException(msg: String, cause: Throwable? = null) : RuntimeException(msg, cause)
}

/** JVM/unit-test key provider: one random 256-bit master key, cached in memory (no Android runtime needed). */
class InMemoryKeyProvider : KeystoreKeyProvider {
    private val master: SecretKey = run {
        val kg = KeyGenerator.getInstance("AES")
        kg.init(256)
        kg.generateKey()
    }

    override fun masterKey(): SecretKey = master
}