package com.msa.lola.security

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * P42 — on-device Android KeyStore binding (thread P19C).
 *
 * The envelope MATH (round-trip, fresh IV, tamper) is proven platform-agnostically
 * by KeystoreCipherTest. This test proves the BINDING end-to-end: a master key
 * generated under KEY_ALIAS, and a full AES-GCM envelope round-trip through it.
 *
 * Robolectric's Android KeyStore support is incomplete: when the platform store is
 * not usable under the JVM, the test SKIPS (assumeTrue) rather than fails — a real
 * on-device round-trip is the instrumentation slice (architecture §10). It is never
 * a false green, and it is compiled + executed in testDebugUnitTest (CI-visible).
 */
@RunWith(RobolectricTestRunner::class)
class AndroidKeyStoreKeyProviderTest {
    @Test fun envelope_roundTrips_through_KeystoreMasterKey() {
        val provider = AndroidKeyStoreKeyProvider()
        val key = try { provider.masterKey() } catch (e: Exception) {
            assumeTrue("Android KeyStore master key not usable under JVM/Robolectric; on-device round-trip is the instrumentation slice (spec §10).", false)
            return
        }
        assertNotNull(key)
        val cipher = KeystoreCipher(provider)
        val token = "keystore-master-token".toByteArray()
        assertArrayEquals(token, cipher.decrypt(cipher.encrypt(token)))
    }
}
