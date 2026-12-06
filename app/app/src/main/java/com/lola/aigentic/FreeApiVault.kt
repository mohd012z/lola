package com.lola.aigentic

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Auto provider credentials: encrypted with Android Keystore; never returned to JS. */
class FreeApiVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("auto_free_v1", Context.MODE_PRIVATE)
    private val alias = "lola_auto_free_v1"
    private fun key(): SecretKey = synchronized(FreeApiVault::class.java) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
    }
    fun save(id: String, token: String, account: String, confirmedFree: Boolean) {
        require(confirmedFree) { "Confirm that billing is disabled or the model is explicitly free" }
        FreeProviders.preset(id, token, account)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        val enc = cipher.doFinal((account + "\n" + token).toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString(id, Base64.encodeToString(cipher.iv + enc, Base64.NO_WRAP)).commit())
    }
    fun remove(id: String) { require(id in FreeProviders.ids); prefs.edit().remove(id).apply() }
    fun configuredIds(): List<String> = FreeProviders.ids.filter { prefs.contains(it) }
    fun candidates(): List<Provider> = FreeProviders.ids.mapNotNull { id ->
        runCatching {
            val value = prefs.getString(id, null) ?: return@runCatching null
            val data = Base64.decode(value, Base64.NO_WRAP)
            require(data.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
            cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
            val parts = String(cipher.doFinal(data.copyOfRange(12, data.size)), Charsets.UTF_8).split("\n", limit = 2)
            FreeProviders.preset(id, parts[1], parts[0])
        }.getOrNull()
    }
}
