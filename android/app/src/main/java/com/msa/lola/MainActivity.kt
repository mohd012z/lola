package com.msa.lola

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.msa.lola.chat.LolaChatBridge
import com.msa.lola.chat.LolaLiveChatScreen
import com.msa.lola.engine.GgufLocalEngine
import com.msa.lola.model.AndroidModelLoader
import com.msa.lola.runtime.LolaRuntimeController

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // P40: the runtime controller is the governing composition boundary —
        // the UI never builds the IntelligenceRouter or a provider directly.
        // Cloud provider injection arrives here (P19C) via registerProviders().
        val localEngine = GgufLocalEngine()
        val controller = LolaRuntimeController(localEngine)
        val modelLoader = AndroidModelLoader(this, localEngine)
        val bridge = LolaChatBridge(controller)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    LolaLiveChatScreen(bridge, modelLoader)
                }
            }
        }
    }
}
