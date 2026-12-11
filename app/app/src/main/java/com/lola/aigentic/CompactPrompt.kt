package com.lola.aigentic

/** Conservative compact profile. Full user prompt is never silently truncated. */
object CompactPrompt {
    enum class Profile { TURBO, BALANCED, DETAIL }
    data class Plan(val text: String, val maxTokens: Int)
    private val standalone = Regex("^(hi|hello|hey|test|what capability (u|you) have|what can you do|who are you|what is 2 \\+ 2)[?!. ]*$", RegexOption.IGNORE_CASE)
    private val detailed = Regex("\\b(detail(ed)?|explain|code|write|implement|compare|analy[sz]e|steps|why|how|terangkan|jelaskan|huraikan|kenapa|bagaimana|analisis|bandingkan|fungsi|kod|baiki|semak)\\b", RegexOption.IGNORE_CASE)
    fun plan(prompt: String, history: List<ChatMessage>, template: String, profile: Profile = Profile.TURBO): Plan {
        val msg = prompt.trim()
        require(msg.isNotEmpty()) { "Empty prompt" }
        require(msg.length <= 3000) { "Prompt exceeds compact mode limit; split into smaller parts" }
        val simple = standalone.matches(msg)
        val system = template.ifBlank { Preferences.DEFAULT_TEMPLATE }
        require(system.length <= 1200) { "System template too long for compact mode; shorten it in Settings" }
        val relevantHistory = if (simple) emptyList() else history.filter {
            (it.role == "user" || it.role == "assistant") &&
            !(it.role == "assistant" && listOf("[L0", "[L7", "[LOCAL", "[AI error]", "[agent failed]").any { p -> it.content.startsWith(p) })
        }
        val recent = SkillMemory.retrieve(msg, relevantHistory)
        // Keep only complete retrieved messages within the history budget.
        val kept = mutableListOf<ChatMessage>()
        var remaining = if (detailed.containsMatchIn(msg) || msg.length > 80) 1000 else 480
        for (m in recent.asReversed()) {
            if (m.content.length + 12 > remaining) break
            kept.add(0,m)
            remaining -= m.content.length + 12
        }
        val base = if (simple) 32 else if (msg.length <= 80 && !detailed.containsMatchIn(msg)) 64 else 128
        val budget = when (profile) {
            Profile.TURBO -> base
            Profile.BALANCED -> base * 2
            Profile.DETAIL -> base * 4
        }
        val input = buildString {
            append(system).append("\nAnswer directly in the user’s language (Bahasa Melayu Malaysia for Malay). Admit missing evidence; omit repetition.\n")
            for (m in kept) append(m.role).append(": ").append(m.content).append("\n")
            append("User: ").append(msg)
        }
        return Plan(input, budget)
    }
}
