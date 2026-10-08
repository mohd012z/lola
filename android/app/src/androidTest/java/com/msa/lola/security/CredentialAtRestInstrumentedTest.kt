package com.msa.lola.security

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * P48 (thread P19H) — the credential-at-rest adversarial test, run in
 * connectedCheck on the CI emulator with the REAL Android Keystore (not the
 * JVM InMemoryKeyProvider unit-test path).
 *
 * Invariants (architecture §3.2 / P19B):
 *  - the token round-trips through the real non-exportable Keystore master key
 *  - the plaintext token is NEVER on disk: not in the secrets file, not in the
 *    DataStore file, not anywhere under the app's files dir
 *  - two encryptions of the same token differ (fresh IV per envelope) but both
 *    decrypt to the token
 *  - a corrupted envelope fails authentication (never a partial plaintext)
 */
@RunWith(AndroidJUnit4::class)
class CredentialAtRestInstrumentedTest {

    private fun appFiles(): File = ApplicationProvider.getApplicationContext<android.content.Context>().filesDir

    @Test fun real_keystore_token_round_trip_and_absent_from_disk() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = SecretStore(SecretStore.defaultFile(appFiles()), KeystoreCipher(AndroidKeyStoreKeyProvider()))
        val token = "lola-device-" + System.nanoTime().toString(36) + "sk-abcdefghij"

        store.put("openai", token)

        // round-trip through the REAL keystore-backed envelope
        assertEquals(token, store.get("openai"))

        // the plaintext token is not on disk: not in the secrets file…
        val secretsFile = SecretStore.defaultFile(appFiles())
        assertTrue("secrets file must exist", secretsFile.isFile)
        assertFalse(
            "plaintext token must not appear in the secrets file",
            secretsFile.readText().contains(token)
        )
        assertFalse(
            "the base64 of the plaintext token must not appear in the secrets file",
            secretsFile.readText().contains(java.util.Base64.getEncoder().encodeToString(token.toByteArray()))
        )
        // …not in the DataStore file, and not anywhere under the app files dir.
        fun walkForPlaintext(dir: File): Boolean {
            if (dir.isFile) return fileContains(dir.readBytes(), token.toByteArray())
            dir.listFiles()?.forEach { if (walkForPlaintext(it)) return true }
            return false
        }
        val datastoreDir = File(context.filesDir, "datastore")
        if (datastoreDir.exists()) {
            assertFalse("plaintext token must not appear in the DataStore file", walkForPlaintext(datastoreDir))
        }
        assertFalse("plaintext token must not appear anywhere under the app files dir", walkForPlaintext(appFiles()))
        // two encryptions of the same token differ (fresh IV) but both decrypt
        val cipher = KeystoreCipher(AndroidKeyStoreKeyProvider())
        val e1 = cipher.encrypt(token.toByteArray(Charsets.UTF_8))
        val e2 = cipher.encrypt(token.toByteArray(Charsets.UTF_8))
        assertTrue(
            "fresh IV per envelope: two encryptions of the same token must differ",
            !e1.contentEquals(e2)
        )
        assertEquals(token, String(cipher.decrypt(e1), Charsets.UTF_8))
        assertEquals(token, String(cipher.decrypt(e2), Charsets.UTF_8))

        // a corrupted envelope fails authentication (never a partial plaintext)
        val corrupted = e1.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        try {
            cipher.decrypt(corrupted)
            throw AssertionError("a corrupted GCM envelope must fail authentication")
        } catch (e: KeystoreCipher.CipherEnvelopeException) {
            // expected — fail-closed, never a partial plaintext
        }

        store.delete("openai")
        assertEquals(null, store.get("openai"))
    }

    /** True if [haystack] contains [needle] as a contiguous subsequence. */
    private fun fileContains(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        if (needle.size > haystack.size) return false
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }
}
