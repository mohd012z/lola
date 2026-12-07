package com.lola.aigentic

import java.io.File

/** User-selected local specialists. No automatic download or cloud routing. */
object ModelRoles {
    val roles = listOf("CHAT", "CODE", "ANALYSIS")
    private val code = Regex("\\b(code|coding|kotlin|java|python|javascript|typescript|html|css|sql|debug|compile|refactor|function|patch|gradle|ndk|cpp|source)\\b", RegexOption.IGNORE_CASE)
    private val analysis = Regex("\\b(reverse engineer(?:ing)?|decompil(?:e|ation)|disassembl(?:e|y)|elf|dex|apk|binary|analy[sz]e|audit)\\b", RegexOption.IGNORE_CASE)
    fun classify(prompt: String): String = when {
        analysis.containsMatchIn(prompt) -> "ANALYSIS"
        code.containsMatchIn(prompt) || Regex("""(?:\b(?:rust|golang|swift|dart|lua|smali|mql4|mql5|bash|powershell|yaml|xml|json|assembly|arm64|wasm)\b|C\+\+|C#)""", RegexOption.IGNORE_CASE).containsMatchIn(prompt) -> "CODE"
        else -> "CHAT"
    }
    private fun file(root: File, role: String): File {
        require(role in roles) { "Invalid role" }
        return File(root, ".role-" + role)
    }
    fun assigned(root: File, role: String): String? =
        file(root, role).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() && ModelStore(root).get(it) != null }
    fun assign(root: File, role: String, id: String) {
        val f = file(root, role)
        require(id.isEmpty() || ModelStore(root).get(id) != null) { "Unknown model" }
        root.mkdirs()
        if (id.isEmpty()) f.delete() else f.writeText(id)
    }
    fun resolve(root: File, role: String): String? = assigned(root, role) ?: ModelStore.loadActiveModelId(root)
}