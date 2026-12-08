package com.lola.aigentic

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal

/** OS-owned authentication only. Never reads biometric images or templates. */
object AppSecurity {
    fun enabled(ctx:Context):Boolean=ctx.getSharedPreferences("lola",Context.MODE_PRIVATE).getBoolean("app_biometric_lock",false)
    fun persist(ctx:Context,enabled:Boolean):Boolean=ctx.getSharedPreferences("lola",Context.MODE_PRIVATE).edit().putBoolean("app_biometric_lock",enabled).commit()
    fun deviceSecure(ctx:Context):Boolean=(ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

    /** API 30+: Class 3 biometrics OR device credential, no weak face downgrade.
     * Older Android versions use the system device credential screen. */
    fun authenticate(activity:Activity,launchCredential:(Intent)->Unit,onResult:(Boolean,String)->Unit):CancellationSignal? {
        if(!deviceSecure(activity)){
            onResult(false,"Configure a secure screen lock in Android Settings first.")
            return null
        }
        if(Build.VERSION.SDK_INT>=30){
            try {
                val manager=activity.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
                val authenticators=android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                if(manager!=null&&manager.canAuthenticate(authenticators)==android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS){
                    val signal=CancellationSignal()
                    val prompt=android.hardware.biometrics.BiometricPrompt.Builder(activity)
                        .setTitle("Unlock LOLA Aigentic")
                        .setSubtitle("Use a strong biometric or device screen lock")
                        .setAllowedAuthenticators(authenticators)
                        .setConfirmationRequired(true)
                        .build()
                    prompt.authenticate(signal,activity.mainExecutor,object:android.hardware.biometrics.BiometricPrompt.AuthenticationCallback(){
                        override fun onAuthenticationSucceeded(result:android.hardware.biometrics.BiometricPrompt.AuthenticationResult){onResult(true,"Authenticated")}
                        override fun onAuthenticationError(errorCode:Int,errString:CharSequence){onResult(false,errString.toString())}
                    })
                    return signal
                }
            }catch(_:Exception){ /* fall back only to device credentials */ }
        }
        @Suppress("DEPRECATION")
        val intent=(activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).createConfirmDeviceCredentialIntent("LOLA Aigentic","Confirm your device screen lock")
        if(intent==null)onResult(false,"Device credential unavailable") else launchCredential(intent)
        return null
    }
}
