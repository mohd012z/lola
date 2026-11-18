package com.msa.lola

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.app.AppOpsManager
import android.os.Process
import android.content.pm.PackageManager
import android.Manifest
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import com.msa.lola.roast.RoastBubbleService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.msa.lola.brain.SkillStore
import com.msa.lola.chat.LolaChatBridge
import com.msa.lola.chat.LolaLiveChatScreen
import com.msa.lola.cloud.ProviderFactory
import com.msa.lola.data.ProviderConfigRepository
import com.msa.lola.engine.GgufLocalEngine
import com.msa.lola.model.AndroidModelLoader
import com.msa.lola.runtime.LolaCloudInjector
import com.msa.lola.runtime.LolaRuntimeController
import com.msa.lola.security.AndroidKeyStoreKeyProvider
import com.msa.lola.security.KeystoreCipher
import com.msa.lola.security.SecretStore
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private fun startRoastBubble() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        val allowed = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
        if (!allowed) {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7315)
            return
        }
        startForegroundService(Intent(this, RoastBubbleService::class.java))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // P40: the runtime controller is the governing composition boundary —
        // the UI never builds the IntelligenceRouter. P42 (thread P19C) wires real
        // cloud injection here via the LolaCloudInjector (single construction point).
        val localEngine = GgufLocalEngine()
        // On-device skill learning ("train deeper"): a competence compiled from
        // episodes in the app's private files dir, reusable with no inference.
        val skillStore = SkillStore(File(filesDir, "skills"))
        val controller = LolaRuntimeController(localEngine, skills = skillStore)
        val modelLoader = AndroidModelLoader(this, localEngine, onModelSwitch = { controller.stopCurrent() })
        val bridge = LolaChatBridge(controller)
        // P42 (thread P19C): REAL cloud injection — the composition root is the
        // only place providers are built. Two-store split: public config from
        // DataStore, tokens from the Keystore-backed SecretStore; the factory
        // is the single construction point; the controller owns the router.
        // No configuration yet => empty list => fail-closed, exactly as before.
        val configRepo = ProviderConfigRepository(this)
        val secrets = SecretStore(SecretStore.defaultFile(filesDir), KeystoreCipher(AndroidKeyStoreKeyProvider()))
        val factory = ProviderFactory()
        val injector = LolaCloudInjector(configRepo, secrets, factory)
        lifecycleScope.launch {
            // P42 (thread P19C): REAL cloud injection — the composition root is
            // the only place providers are built. No configuration => empty list =>
            // fail-closed, exactly as before. Live re-injection on every config
            // change: a provider saved/removed in settings flows in with no restart.
            injector.injectNow(controller)
            configRepo.ids.collect { injector.injectNow(controller) }
        }
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        LolaLiveChatScreen(bridge, modelLoader, configRepo, secrets, factory)
                        Button(onClick = { startRoastBubble() }, modifier = Modifier.align(Alignment.TopEnd)) {
                            Text("🔥 Roast")
                        }
                    }
                }
            }
        }
    }
}