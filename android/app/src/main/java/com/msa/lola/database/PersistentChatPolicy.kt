package com.msa.lola.database

import com.msa.lola.chat.LocalChatCommand

/** Prepare a local-only conversation turn before writing history or invoking inference. */
internal object PersistentChatPolicy {
    sealed interface Decision {
        data class Ready(val storedText: String, val modelText: String) : Decision
        data class Help(val message: String) : Decision
    }

    fun prepare(input: String): Decision {
        val text = input.trim()
        if (text.isBlank() || text.length > 4000) return Decision.Help("Enter a message of 1–4000 characters.")
        val command = LocalChatCommand.parse(text) ?: return Decision.Ready(text, text)
        if (command.kind != LocalChatCommand.Kind.SPECIALIST)
            return Decision.Help("Use file and Work search commands on the main local chat screen.")
        val role = command.specialist ?: return Decision.Help("Select a local specialist.")
        if (command.argument.isBlank()) return Decision.Help("Enter a task after the specialist name.")
        return Decision.Ready(text, role.prompt(command.argument))
    }
}
