package com.msa.lola.database

import com.msa.lola.chat.LolaSpecialist
import com.msa.lola.database.PersistentChatPolicy.Decision

fun main() {
    var n = 0
    fun test(name: String, body: () -> Unit) { body(); println("PASS $name"); n++ }
    test("normal text preserved") { check(PersistentChatPolicy.prepare(" hello ") == Decision.Ready("hello", "hello")) }
    test("all 12 specialists preserve visible input and add advisory instructions") {
        LolaSpecialist.entries.forEach { role ->
            val input = role.command + "inspect"; val plan = PersistentChatPolicy.prepare(input) as Decision.Ready
            check(plan.storedText == input); check(plan.modelText == role.prompt("inspect"))
        }
    }
    test("case insensitive role") { check((PersistentChatPolicy.prepare("/SPECIALIST repair inspect") as Decision.Ready).modelText.contains("Repair Doctor")) }
    test("unknown or empty specialist rejected") { listOf("/specialist", "/specialist unknown data", "/specialist repair").forEach { check(PersistentChatPolicy.prepare(it) is Decision.Help) } }
    test("file commands remain reserved") { listOf("/find-files", "/ASK-FILES private", "/search-work text").forEach { check(PersistentChatPolicy.prepare(it) is Decision.Help) } }
    test("bounds") { check(PersistentChatPolicy.prepare(" ") is Decision.Help); check(PersistentChatPolicy.prepare("x".repeat(4001)) is Decision.Help); check(PersistentChatPolicy.prepare("x".repeat(4000)) is Decision.Ready) }
    println("$n/6 persistent chat checks passed")
}
