package com.msa.lola.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * P42 — the on-device [KeystoreKeyProvider]: the master credential key lives in
 * the Android Keystore as a NON-EXPORTABLE AES key under [KeystoreCipher.KEY_ALIAS].
 *
 * Generated once, reused for every credential (architecture §3.2: "one Keystore
 * master key is enough; don't generate a new hardware-backed key per request").
 * On API 26+ (minSdk) the key is software-protected by default; requiring
 * hardware attestation is a P19J hardening decision, not a v1 default.
 *
 * The returned [SecretKey] handle's `encoded` form is empty by design (the key
 * material never leaves the secure element) — `Cipher.init` uses the handle
 * directly, which is the supported Android Keystore usage.
 */
class AndroidKeyStoreKeyProvider(
    private val keyStoreName: String = "AndroidKeyStore",
    private val alias: String = KeystoreCipher.KEY_ALIAS,
) : KeystoreKeyProvider {
    // P48: the cipher init contract differs for keys in the real KeyStore
    // (caller-provided IV not permitted on encrypt) — see KeystoreCipher.
    override val keystoreBacked: Boolean = true

    @Volatile
    private var cached: SecretKey? = null

    override fun masterKey(): SecretKey {
        cached?.let { return it }
        val ks = KeyStore.getInstance(keyStoreName).apply { load(null) }
        var key = ks.getKey(alias, null) as? SecretKey
        if (key == null) {
            val spec = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).apply {
                setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                setKeySize(256)
            }.build()
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, keyStoreName)
            kg.init(spec)
            key = kg.generateKey()
        }
        cached = key
        return key
    }
}