package com.msa.lola.engine

fun main() {
    var passed = 0
    fun test(name: String, block: () -> Unit) { block(); println("PASS $name"); passed++ }
    test("valid batch") { check(ToolRunGuard().admit(listOf("a" to "{}", "b" to "{}")) == null) }
    test("duplicate within batch") { check(ToolRunGuard().admit(listOf("a" to "{}", "a" to "{}")) == "DUPLICATE_TOOL_CALL") }
    test("duplicate across rounds") { val g = ToolRunGuard(); check(g.admit(listOf("a" to "{}")) == null); check(g.admit(listOf("a" to "{}")) == "DUPLICATE_TOOL_CALL") }
    test("budget across rounds") { val g = ToolRunGuard(2); check(g.admit(listOf("a" to "{}")) == null); check(g.admit(listOf("b" to "{}", "c" to "{}")) == "TOOL_BUDGET_EXCEEDED"); check(g.admit(listOf("b" to "{}")) == null) }
    test("blank ID") { check(ToolRunGuard().admit(listOf(" " to "{}")) == "INVALID_TOOL_CALL") }
    test("oversize ID") { check(ToolRunGuard().admit(listOf("x".repeat(129) to "{}")) == "INVALID_TOOL_CALL") }
    test("oversize arguments") { check(ToolRunGuard(2, 3).admit(listOf("a" to "1234")) == "INVALID_TOOL_CALL") }
    test("rejected batch does not consume IDs") { val g = ToolRunGuard(); check(g.admit(listOf("a" to "{}", "a" to "{}")) != null); check(g.admit(listOf("a" to "{}")) == null) }
    test("fresh run resets budget") { check(ToolRunGuard(1).admit(listOf("a" to "{}")) == null); check(ToolRunGuard(1).admit(listOf("a" to "{}")) == null) }
    test("invalid configuration rejected") { check(runCatching { ToolRunGuard(0) }.isFailure); check(runCatching { ToolRunGuard(1,0) }.isFailure) }
    println("$passed/10 checks passed")
}
