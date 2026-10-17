package com.msa.lola

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.msa.lola.chat.AgentProfileStore
import com.msa.lola.chat.ChatHistoryStore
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // P40: the runtime controller is the governing composition boundary —
        // the UI never builds the IntelligenceRouter. P42 (thread P19C) wires real
        // cloud injection here via the LolaCloudInjector (single construction point).
        val localEngine = GgufLocalEngine()
        val controller = LolaRuntimeController(localEngine)
        val modelLoader = AndroidModelLoader(this, localEngine, onModelSwitch = { controller.stopCurrent() })
        val bridge = LolaChatBridge(controller)
        // Chat history persistence + resume (Anam direction): the store is
        // DataStore-backed (LOCAL_ONLY — prompts/answers only, never a token);
        // the bridge loads it on launch and records every completed turn.
        bridge.historyStore = ChatHistoryStore(this)
        // Multi-agent roster (Anam: up to 10 agents, each with a selectable
        // professional capability type) — DataStore-backed, LOCAL_ONLY.
        bridge.agentStore = AgentProfileStore(this)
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
                    LolaLiveChatScreen(bridge, modelLoader, configRepo, secrets, factory)
                }
            }
        }
    }
}