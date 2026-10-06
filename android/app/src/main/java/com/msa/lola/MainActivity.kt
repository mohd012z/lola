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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bridge = LolaChatBridge(IntelligenceRouter(GgufLocalEngine()))
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    LolaLiveChatScreen(bridge)
                }
            }
        }
    }
}
