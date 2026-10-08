package com.msa.lola.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KeystoreCipherTest {
    @Test fun roundTrip() {
        val c = KeystoreCipher(InMemoryKeyProvider())
        val token = "sk-test-0123456789secret".toByteArray(Charsets.UTF_8)
        val env = c.encrypt(token)
        assertArrayEquals(token, c.decrypt(env))
    }

    @Test fun freshIv_perEncryption() {
        val c = KeystoreCipher(InMemoryKeyProvider())
        val env1 = c.encrypt("same".toByteArray())
        val env2 = c.encrypt("same".toByteArray())
        // same plaintext+key, different IV -> different envelopes
        assertFalse("GCM envelopes must not be byte-identical (IV reuse)", env1.contentEquals(env2))
        // both still decrypt
        assertEquals("same", String(c.decrypt(env1)))
        assertEquals("same", String(c.decrypt(env2)))
    }

    @Test fun tamperedEnvelope_failsAuthentication() {
        val c = KeystoreCipher(InMemoryKeyProvider())
        val env = c.encrypt("secret-token".toByteArray())
        env[env.size - 1] = (env[env.size - 1] + 1).toByte()
        try {
            c.decrypt(env)
            fail("tampered envelope must throw CipherEnvelopeException")
        } catch (e: KeystoreCipher.CipherEnvelopeException) {
            // expected
        }
    }

    @Test fun wrongKey_failsAuthentication() {
        val a = KeystoreCipher(InMemoryKeyProvider())
        val b = KeystoreCipher(InMemoryKeyProvider())
        val env = a.encrypt("token".toByteArray())
        try {
            b.decrypt(env)
            fail("envelope from another master key must not decrypt")
        } catch (e: KeystoreCipher.CipherEnvelopeException) {
            // expected
        }
    }

    @Test fun envelope_layout_version_iv_ciphertext() {
        val c = KeystoreCipher(InMemoryKeyProvider())
        val env = c.encrypt("x".toByteArray())
        assertEquals(KeystoreCipher.ENVELOPE_VERSION, env[0].toInt())
        // 1 version + 12 IV + (1 + 16 GCM tag) ciphertext for a 1-byte plaintext
        assertEquals(1 + KeystoreCipher.IV_BYTES + 1 + KeystoreCipher.GCM_TAG_BITS / 8, env.size)
    }

    @Test fun shortEnvelope_rejected() {
        val c = KeystoreCipher(InMemoryKeyProvider())
        try {
            c.decrypt(ByteArray(5))
            fail("too-short envelope must be rejected")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }
}
