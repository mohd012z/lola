package com.lola.aigentic

import java.io.File

/** Bounded, user-authored role skills and extractive history retrieval. Never executes tools. */
object SkillMemory {
    private val word = Regex("[A-Za-z_][A-Za-z_0-9]{3,}")
    private val ignored = setOf("what","this","that","with","from","please","code","write","explain","analyze","analyse","about","could","would","have")
    private fun terms(s: String): Set<String> = word.findAll(s.lowercase()).map { it.value }.filterNot { it in ignored }.toSet()
    fun retrieve(prompt: String, history: List<ChatMessage>): List<ChatMessage> {
        val recent = history.takeLast(3)
        val query = terms(prompt)
        if (query.isEmpty() || history.size <= 3) return recent
        val older = history.dropLast(3).mapIndexed { i, m ->
            Triple(i, m, terms(m.content).intersect(query).size)
        }.filter { it.third > 0 }
            .sortedWith(compareByDescending<Triple<Int,ChatMessage,Int>> { it.third }.thenByDescending { it.first })
            .take(1).map { ChatMessage(it.second.role,BrainMemory.excerpt(it.second.content,query,350)) }
        return older + recent
    }
    private fun file(root: File, role: String): File {
        require(role in ModelRoles.roles) { "Invalid skill role" }
        return File(root, ".skill-" + role)
    }
    fun note(root: File, role: String): String =
        file(root, role).takeIf { it.isFile }?.readText()?.take(350).orEmpty()
    fun save(root: File, role: String, text: String) {
        val f = file(root, role)
        require(text.length <= 350) { "Skill exceeds 350 characters" }
        root.mkdirs()
        if (text.isBlank()) f.delete() else f.writeText(text)
    }
    fun decorate(root: File, role: String, template: String): String {
        val base = template.ifBlank { Preferences.DEFAULT_TEMPLATE }
        val skill = when (role) {
            "CODE" -> "For code: preserve interfaces; propose focused edits and tests; never claim unrun tests passed."
            "ANALYSIS" -> "For analysis: distinguish observations from hypotheses; cite provided offsets or lines; do not invent tool results."
            else -> "Give concise answers; identify uncertainty."
        }
        val extra = "\n" + skill + note(root,role).takeIf { it.isNotBlank() }?.let { "\nUser skill: " + it }.orEmpty()
        return base + extra.take((1200-base.length).coerceAtLeast(0))
    }
}
