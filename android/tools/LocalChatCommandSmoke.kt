import com.msa.lola.chat.LocalChatCommand
import com.msa.lola.chat.LolaSpecialist
import com.msa.lola.chat.LocalChatCommand.Kind

fun main() {
    var count = 0
    fun test(name: String, action: () -> Unit) { action(); println("PASS $name"); count++ }
    test("twelve unique advisory roles") { check(LolaSpecialist.entries.size == 12); check(LolaSpecialist.entries.map { it.command }.distinct().size == 12) }
    test("all menu commands round-trip") { LolaSpecialist.entries.forEach { check(LocalChatCommand.parse(it.command + "review evidence") == LocalChatCommand(Kind.SPECIALIST, "review evidence", it)) } }
    test("bare Work command remains local") { check(LocalChatCommand.parse("/search-work") == LocalChatCommand(Kind.SEARCH_WORK, "")) }
    test("case and whitespace Work command") { check(LocalChatCommand.parse(" \t/SEARCH-WORK\tprivate notes  ") == LocalChatCommand(Kind.SEARCH_WORK, "private notes")) }
    test("find and ask commands remain local even blank") { check(LocalChatCommand.parse("/find-files")?.kind == Kind.FIND_FILES); check(LocalChatCommand.parse("/ASK-FILES  ")?.kind == Kind.ASK_FILES) }
    test("unknown specialist stays reserved") { val c = LocalChatCommand.parse("/specialist unknown private text")!!; check(c.kind == Kind.SPECIALIST && c.specialist == null && c.argument == "private text") }
    test("empty specialist stays reserved") { val c = LocalChatCommand.parse("/specialist")!!; check(c.kind == Kind.SPECIALIST && c.specialist == null && c.argument.isEmpty()) }
    test("case-insensitive specialist") { check(LocalChatCommand.parse("/SpEcIaLiSt RePaIr\ncheck")?.specialist == LolaSpecialist.REPAIR) }
    test("normal prompt not hijacked") { check(LocalChatCommand.parse("Explain /search-work") == null); check(LocalChatCommand.parse("/search-work-extra") == null); check(LocalChatCommand.parse(" ") == null) }
    test("specialist prompt contains role and evidence boundary") { val p = LolaSpecialist.TESTER.prompt("test it"); check(p.contains("Tester") && p.contains("Do not claim tool execution") && p.endsWith("test it")) }
    test("blank task rejected") { check(runCatching { LolaSpecialist.REPAIR.prompt("   ") }.isFailure) }
    test("oversize task rejected") { check(runCatching { LolaSpecialist.REPAIR.prompt("x".repeat(4001)) }.isFailure); check(LolaSpecialist.REPAIR.prompt("x".repeat(4000)).endsWith("x".repeat(4000))) }
    println("$count/12 host Kotlin checks passed")
}
