package com.lola.aigentic

/**
 * Editable display/assistant preferences — Kotlin port of lola_preferences.py
 * with the same ranges and the same defaults-deny posture. Pure JVM so it is
 * unit-testable off-device.
 */
class Preferences(
    var fontSize: Int = DEFAULT_FONT_SIZE,
    var ttsEnabled: Boolean = false,
    var ttsRate: Float = DEFAULT_TTS_RATE,
    var chatStyle: String = DEFAULT_CHAT_STYLE,
    var template: String = DEFAULT_TEMPLATE,
    var instruction: String = DEFAULT_INSTRUCTION
) {
    class ProfileError(msg: String) : Exception(msg)

    init { check() }

    fun check() {
        require(fontSize in MIN_FONT_SIZE..MAX_FONT_SIZE) {
            "font_size must be an int in [${MIN_FONT_SIZE},${MAX_FONT_SIZE}], got $fontSize"
        }
        require(ttsRate in MIN_TTS_RATE..MAX_TTS_RATE) {
            "tts_rate must be in [$MIN_TTS_RATE,$MAX_TTS_RATE], got $ttsRate"
        }
        require(chatStyle in CHAT_STYLES) {
            "chat_style must be one of $CHAT_STYLES, got $chatStyle"
        }
        require(template.length <= MAX_TEXT_FIELD) { "template exceeds $MAX_TEXT_FIELD chars" }
        require(instruction.length <= MAX_TEXT_FIELD) { "instruction exceeds $MAX_TEXT_FIELD chars" }
    }

    fun toJson(): String = buildString {
        append("{")
        append("\"font_size\":").append(fontSize)
        append(",\"tts_enabled\":").append(ttsEnabled)
        append(",\"tts_rate\":").append(String.format("%.1f", ttsRate))
        append(",\"chat_style\":\"").append(esc(chatStyle)).append('"')
        append(",\"template\":\"").append(esc(template)).append('"')
        append(",\"instruction\":\"").append(esc(instruction)).append('"')
        append("}")
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

    companion object {
        const val DEFAULT_FONT_SIZE = 16
        const val MIN_FONT_SIZE = 10
        const val MAX_FONT_SIZE = 40
        const val DEFAULT_TTS_RATE = 1.0f
        const val MIN_TTS_RATE = 0.5f
        const val MAX_TTS_RATE = 2.0f
        const val DEFAULT_CHAT_STYLE = "concise"
        val CHAT_STYLES = listOf("concise", "detailed", "formal", "casual", "technical")
        const val DEFAULT_TEMPLATE = "You are LOLA, a concise, evidence-first assistant."
        const val DEFAULT_INSTRUCTION = "Prefer verified evidence over assumption. Cite what you relied on."
        const val MAX_TEXT_FIELD = 16 * 1024

        fun fromJson(json: String): Preferences {
            fun str(key: String, default: String): String {
                val m = Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json) ?: return default
                return m.groupValues[1].replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\")
            }
            fun int(key: String, default: Int): Int {
                val m = Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(json) ?: return default
                return m.groupValues[1].toInt()
            }
            fun bool(key: String, default: Boolean): Boolean {
                val m = Regex("\"$key\"\\s*:\\s*(true|false)").find(json) ?: return default
                return m.groupValues[1] == "true"
            }
            fun float(key: String, default: Float): Float {
                val m = Regex("\"$key\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").find(json) ?: return default
                return m.groupValues[1].toFloat()
            }
            return Preferences(
                fontSize = int("font_size", DEFAULT_FONT_SIZE),
                ttsEnabled = bool("tts_enabled", false),
                ttsRate = float("tts_rate", DEFAULT_TTS_RATE),
                chatStyle = str("chat_style", DEFAULT_CHAT_STYLE),
                template = str("template", DEFAULT_TEMPLATE),
                instruction = str("instruction", DEFAULT_INSTRUCTION)
            ).also { it.check() }
        }
    }
}
