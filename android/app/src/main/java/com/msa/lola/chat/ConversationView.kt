package com.msa.lola.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * The on-screen conversation log (the "chat" that was missing — the old screen
 * showed only the LAST answer, replacing itself on every send).
 *
 * - Each [StoredTurn] renders as a Q&A PAIR: the user's question (right,
 *   primaryContainer) + the answer (left, surfaceVariant card).
 * - Stops and errors are shown honestly, not silently dropped.
 * - Agent turns carry provenance (via/rounds/tools).
 * - Follow-up questions render as tappable chips (via [onFollowup]) that
 *   prefill the composer — the old `ActionRow` wired these to a no-op default
 *   (dead buttons); they are now functional.
 * - Empty state = a plain, friendly prompt (no fake answer).
 * - Auto-scrolls to the newest turn.
 */
@Composable
fun ConversationView(
    history: List<StoredTurn>,
    loading: Boolean,
    loadingLine: String,
    onFollowup: (String) -> Unit,
    textScale: Float = 1f,
) {
    val scroll = rememberScrollState()
    LaunchedEffect(history.size, loading) {
        if (history.isNotEmpty() || loading) scroll.animateScrollTo(scroll.maxValue)
    }
    // Font scale (editable parameter, Anam: "font size") — scales the turn text.
    val bodyStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = MaterialTheme.typography.bodyLarge.fontSize * textScale,
    )
    val labelStyle = MaterialTheme.typography.labelMedium.copy(
        fontSize = MaterialTheme.typography.labelMedium.fontSize * textScale,
    )
    val smallStyle = MaterialTheme.typography.bodySmall.copy(
        fontSize = MaterialTheme.typography.bodySmall.fontSize * textScale,
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (history.isEmpty() && !loading) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("LOLA", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                Text(
                    "Ask anything. Attach a document for an offline read + OCR. " +
                        "Your chat stays on this device and resumes on relaunch.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        history.forEach { turn ->
            TurnPair(turn, onFollowup = onFollowup,
                bodyStyle = bodyStyle, labelStyle = labelStyle, smallStyle = smallStyle)
        }
        if (loading) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(loadingLine.ifBlank { "Thinking…" }, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun TurnPair(
    turn: StoredTurn,
    onFollowup: (String) -> Unit,
    bodyStyle: androidx.compose.ui.text.TextStyle,
    labelStyle: androidx.compose.ui.text.TextStyle,
    smallStyle: androidx.compose.ui.text.TextStyle,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // User question — right-aligned.
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomEnd) {
            Surface(
                shape = RoundedCornerShape(16.dp, 4.dp, 16.dp, 16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(turn.user, modifier = Modifier.padding(12.dp), style = bodyStyle)
            }
        }
        // Answer — left-aligned.
        Surface(
            shape = RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        when {
                            turn.stopped -> "STOPPED"
                            turn.error.isNotBlank() -> "ERROR"
                            turn.local -> "LOCAL • ${turn.provider}"
                            else -> "PROVIDER • ${turn.provider}"
                        },
                        style = labelStyle,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                    // Multi-agent: which agent produced this answer (identifies the work).
                    if (turn.agent.isNotBlank()) {
                        Text(turn.agent, style = smallStyle,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    Text(turn.tsTime(), style = smallStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val body = if (turn.error.isNotBlank()) turn.error else turn.text
                if (body.isNotBlank()) Text(body, style = bodyStyle)
                if (turn.via.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("AGENT", style = labelStyle)
                            Text(
                                "via ${turn.via} • ${turn.status} • " +
                                    "${turn.rounds} round${if (turn.rounds == 1) "" else "s"}",
                                style = smallStyle,
                            )
                            if (turn.tools.isNotEmpty()) {
                                Text("Tools the model called", style = labelStyle)
                                turn.tools.forEach { Text("• $it", style = smallStyle) }
                            } else {
                                Text("No tools needed — answered directly.", style = smallStyle)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Compact device-local HH:mm for a turn timestamp. */
private fun StoredTurn.tsTime(): String {
    if (ts <= 0) return ""
    val secs = ts / 1000
    return "%02d:%02d".format(((secs / 3600) % 24).toInt(), ((secs / 60) % 60).toInt())
}

/**
 * Tappable follow-up chips — the old `LolaChatScreen.ActionRow` rendered these
 * wired to a no-op `onAction` default (dead). They now prefill the composer so
 * the person can refine the question in one tap.
 */
@Composable
fun FollowupChips(labels: List<String>, onFollowup: (String) -> Unit) {
    if (labels.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        labels.forEach { label ->
            FilterChip(
                selected = false,
                onClick = { onFollowup(label) },
                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
            )
        }
    }
}
