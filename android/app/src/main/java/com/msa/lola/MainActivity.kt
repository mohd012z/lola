package com.msa.lola

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import com.msa.lola.telegram.RemoteGgufBridge
import com.msa.lola.telegram.RemoteGgufPanel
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
    private var remoteGguf: RemoteGgufBridge? = null

    override fun onStop() {
        remoteGguf?.stop()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // P40: the runtime controller is the governing composition boundary —
        // the UI never builds the IntelligenceRouter. P42 (thread P19C) wires real
        // cloud injection here via the LolaCloudInjector (single construction point).
        val localEngine = GgufLocalEngine()
        val telegram = RemoteGgufBridge(localEngine, lifecycleScope)
        remoteGguf = telegram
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
            configRepo.changes.collect { injector.injectNow(controller) }
        }
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize()) {
                        RemoteGgufPanel(telegram)
                        Box(Modifier.weight(1f)) {
                            LolaLiveChatScreen(bridge, modelLoader, configRepo, secrets, factory)
                        }
                    }
                }
            }
        }
    }
}