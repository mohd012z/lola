package com.msa.lola.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * The LOLA Aigentic UI (Anam: "please use lola aigentic ui and combine in lola",
 * 2026-10-17). The old WebView app (commit 1b640d8, app/app/src/main/assets/
 * index.html) had a distinctive dark-navy identity; this theme port it to
 * Material3 so EVERY screen (chat, agents, settings hub, providers, models)
 * shares it:
 *
 *   --bg:#07101c  --panel:#101a2d  --panel2:#0b1526  --line:#273a59
 *   --text:#edf4ff --muted:#9fb1cc --accent:#77a9ff
 *   --ok:#58d7a7   --warn:#ffc45e  --bad:#ff6b80
 *   cards radius 12–16px, pill chips, dark scheme (color-scheme:dark)
 */
val LolaBg = Color(0xFF07101C)
val LolaPanel = Color(0xFF101A2D)
val LolaPanel2 = Color(0xFF0B1526)
val LolaLine = Color(0xFF273A59)
val LolaText = Color(0xFFEDF4FF)
val LolaMuted = Color(0xFF9FB1CC)
val LolaAccent = Color(0xFF77A9FF)
val LolaOk = Color(0xFF58D7A7)
val LolaWarn = Color(0xFFFFC45E)
val LolaBad = Color(0xFFFF6B80)
// user bubble (msg.user) #16294a / border #2c4a7a
val LolaUserBubble = Color(0xFF16294A)
val LolaUserBubbleLine = Color(0xFF2C4A7A)
// assistant bubble (msg.assistant) uses --panel2

val LolaColorScheme = darkColorScheme(
    primary = LolaAccent,
    onPrimary = Color(0xFF04101F),
    primaryContainer = Color(0xFF12233D),
    onPrimaryContainer = LolaText,
    secondary = LolaOk,
    onSecondary = Color(0xFF04231A),
    secondaryContainer = LolaPanel,
    onSecondaryContainer = LolaText,
    tertiary = LolaWarn,
    background = LolaBg,
    onBackground = LolaText,
    surface = LolaPanel2,
    onSurface = LolaText,
    surfaceVariant = LolaPanel,
    onSurfaceVariant = LolaMuted,
    outline = LolaLine,
    error = LolaBad,
    onError = Color(0xFF2B060D),
)

@Composable
fun LolaAigenticTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LolaColorScheme,
        content = content,
    )
}
