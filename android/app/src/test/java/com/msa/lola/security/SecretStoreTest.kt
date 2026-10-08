package com.msa.lola.security

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SecretStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun store(): SecretStore =
        SecretStore(File(tmp.root, "secrets_v1"), KeystoreCipher(InMemoryKeyProvider()))

    @Test fun putThenGet_roundTrip() {
        val s = store()
        s.put("openai", "sk-abc123")
        assertEquals("sk-abc123", s.get("openai"))
    }

    @Test fun token_isNotPlaintextOnDisk() {
        val s = store()
        s.put("openai", "sk-plaintext-marker-9999")
        val raw = s.ids().let { _ -> File(tmp.root, "secrets_v1").readText() }
        assertTrue("token must not appear in plaintext", !raw.contains("sk-plaintext-marker-9999"))
        assertTrue("store keeps the magic line", raw.startsWith("LOLA-SECRETS-V1"))
    }

    @Test fun absentProvider_isNull() {
        val s = store()
        assertNull(s.get("never-set"))
    }

    @Test fun delete_removesEntry() {
        val s = store()
        s.put("a", "1")
        s.put("b", "2")
        s.delete("a")
        assertNull(s.get("a"))
        assertEquals("2", s.get("b"))
        assertEquals(listOf("b"), s.ids())
    }

    @Test fun reload_fromDisk_persists() {
        val f = File(tmp.root, "secrets_v1")
        val keyProvider = InMemoryKeyProvider()
        val first = SecretStore(f, KeystoreCipher(keyProvider))
        first.put("openai", "persisted-token")
        // simulate relaunch: new store object, same file, SAME master key
        val second = SecretStore(f, KeystoreCipher(keyProvider))
        assertEquals("persisted-token", second.get("openai"))
    }

    @Test fun corruptStore_isFailClosed_notCrash() {
        val f = File(tmp.root, "secrets_v1")
        f.writeText("LOLA-SECRETS-V1\nopenai not-base64!!")
        val s = SecretStore(f, KeystoreCipher(InMemoryKeyProvider()))
        // corrupt line skipped on load -> lookup null, no exception
        assertNull(s.get("openai"))
    }
}
