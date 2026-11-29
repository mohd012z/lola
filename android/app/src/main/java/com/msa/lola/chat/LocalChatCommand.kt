package com.msa.lola.chat

import java.util.Locale

/** Static advisory roles. Selecting one does not execute a tool or start inference. */
enum class LolaSpecialist(val title: String, val instruction: String) {
    ORCHESTRATOR("Orchestrator", "Plan the task and suggest specialists without invoking them."),
    RESEARCH("Research", "Research using available evidence. Identify missing citations."),
    DEVELOPER("Developer", "Propose reviewable code changes, never claim unexecuted edits."),
    BUILDER("Builder", "Analyze build configuration and report reproducible steps."),
    TESTER("Tester", "Develop positive and negative tests; distinguish planned from executed."),
    REPAIR("Repair Doctor", "Investigate root cause and test competing explanations."),
    SECURITY("Security", "Audit security, privacy, secrets and permissions."),
    MEMORY("Memory", "Analyze explicitly supplied knowledge with source attribution."),
    DOCUMENT("Document AI", "Analyze supplied documents and flag OCR uncertainty."),
    ANDROID("Android", "Review Android source, lifecycle, Gradle and APK evidence."),
    INTEGRATION("Integration", "Design authorized connectors without invoking them."),
    VERIFIER("Verifier", "Independently check claims against evidence and limitations.");

    val command: String get() = "/specialist ${name.lowercase(Locale.ROOT)} "
    fun prompt(task: String): String {
        require(task.isNotBlank() && task.length <= 4000) { "Enter a task of 1–4000 characters." }
        return "LOLA local advisory specialist: $title\nRole: $instruction\n" +
            "Use only the supplied text and local inference. Do not claim tool execution, file access, " +
            "web research, edits, builds or tests without evidence. Report FACT, EVIDENCE, UNKNOWN, NEXT ACTION.\n" +
            "User task:\n" + task
    }
}

/** Reserved local commands must never fall through to normal or agent routing, even if invalid. */
data class LocalChatCommand(val kind: Kind, val argument: String, val specialist: LolaSpecialist? = null) {
    enum class Kind { FIND_FILES, ASK_FILES, SEARCH_WORK, SPECIALIST }

    companion object {
        fun parse(input: String): LocalChatCommand? {
            val clean = input.trim()
            val verb = clean.takeWhile { !it.isWhitespace() }
            val argument = clean.drop(verb.length).trim()
            return when (verb.lowercase(Locale.ROOT)) {
                "/find-files" -> LocalChatCommand(Kind.FIND_FILES, argument)
                "/ask-files" -> LocalChatCommand(Kind.ASK_FILES, argument)
                "/search-work" -> LocalChatCommand(Kind.SEARCH_WORK, argument)
                "/specialist" -> {
                    val id = argument.takeWhile { !it.isWhitespace() }
                    val role = LolaSpecialist.entries.firstOrNull { it.name.equals(id, ignoreCase = true) }
                    LocalChatCommand(Kind.SPECIALIST, argument.drop(id.length).trim(), role)
                }
                else -> null
            }
        }
    }
}
