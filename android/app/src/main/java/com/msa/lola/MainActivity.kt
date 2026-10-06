package com.msa.lola

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import com.msa.lola.chat.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    LolaChatScreen(previewResponse())
                }
            }
        }
    }
}

private fun previewResponse() = LolaResponseV1(
    breadcrumb = TaskBreadcrumb("LOLA", "Chat Engine", "Progressive renderer", "IMPLEMENT"),
    answer = RefinedAnswerUi(
        lead = "LOLA chat renderer is connected to the response-v1 UI contract.",
        sections = listOf(
            AnswerSection("Status", "Native Compose renderer active."),
            AnswerSection("Next", "Wire the live runtime transport after renderer validation."),
        ),
        confidence = "UNVERIFIED",
    ),
    followups = listOf(ActionUi("test", "Test the renderer", "TEST", "progressive renderer")),
    recommendations = listOf(ActionUi("runtime", "Validate runtime bridge", "VALIDATE", "Android runtime bridge")),
    evidence = EvidenceUi("UNVERIFIED"),
    safeFlow = "TASK #progressive-renderer\n✓ Render response contract\n○ Runtime bridge",
)
