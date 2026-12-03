package com.msa.lola.brain

fun main() {
    val m = LocalConversationMemory(recentLimit = 2, summaryLimit = 1, excerptBytes = 16)
    check(m.contextFor("first") == "first")
    m.remember("first", "answer one")
    check(m.contextFor("next").contains("answer one"))
    m.remember("second", "answer two")
    m.remember("third", "answer three")
    check(m.summary().contains("first"))
    m.remember("fourth", "answer four")
    check(!m.contextFor("next").contains("answer one") && m.summary().contains("second"))
    val unicode = LocalConversationMemory(excerptBytes = 17)
    unicode.remember("你好😀😀😀😀", "مرحبا")
    val result = unicode.contextFor("Apa khabar?")
    check(result.contains("你好😀😀") && !result.contains('\uFFFD') && result.endsWith("Apa khabar?"))
    unicode.remember("ignored", " ")
    check(!unicode.contextFor("next").contains("ignored"))
    check(LocalConversationMemory().contextFor("isolated") == "isolated")
    m.clear()
    check(m.summary().isEmpty() && m.contextFor("reset") == "reset")
    println("8/8 host checks passed")
}
