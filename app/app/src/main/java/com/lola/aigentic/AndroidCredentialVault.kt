package com.lola.aigentic

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Android Keystore AES-256/GCM. Authentication UI and encryption are separate:
 * the key is device/app-bound, not biometrically auth-per-use. */
object AndroidCredentialVault:CredentialCodec {
    private const val ALIAS="lola.provider.credentials.v1"
    private val lock=Any()
    private fun key(create:Boolean):SecretKey=synchronized(lock){
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        val existing=store.getKey(ALIAS,null) as? SecretKey
        if(existing!=null)return@synchronized existing
        check(create){"Credential encryption key unavailable"}
        val generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true).build())
        generator.generateKey()
    }
    override fun seal(id:String,plain:String):String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(true))
        cipher.updateAAD(("lola-provider:"+id).toByteArray(Charsets.UTF_8))
        val encrypted=cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return "v1."+Base64.encodeToString(cipher.iv,Base64.NO_WRAP)+"."+Base64.encodeToString(encrypted,Base64.NO_WRAP)
    }
    override fun open(id:String,sealed:String):String {
        val parts=sealed.split('.')
        require(parts.size==3&&parts[0]=="v1"){"Invalid credential envelope"}
        val nonce=Base64.decode(parts[1],Base64.NO_WRAP)
        require(nonce.size==12){"Invalid credential nonce"}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,nonce))
        cipher.updateAAD(("lola-provider:"+id).toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(Base64.decode(parts[2],Base64.NO_WRAP)),Charsets.UTF_8)
    }
}
