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
import com.msa.lola.engine.IntelligenceRouter
import com.msa.lola.model.AndroidModelLoader

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val localEngine = GgufLocalEngine()
        val modelLoader = AndroidModelLoader(this, localEngine)
        val bridge = LolaChatBridge(IntelligenceRouter(localEngine))
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    LolaLiveChatScreen(bridge, modelLoader)
                }
            }
        }
    }
}
