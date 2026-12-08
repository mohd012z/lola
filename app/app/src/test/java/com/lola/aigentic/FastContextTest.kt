package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.io.File

class FastContextTest {
    @Test fun exactFileWinsAndKeepsLineEvidence() {
        val r=FastContext.search("repair Widget.kt error",listOf(
            FastContext.Candidate("other.kt") { "fun error() = 0" },
            FastContext.Candidate("src/Widget.kt") { "package sample\nfun error() = 1\n" }))
        assertEquals("src/Widget.kt",r.hits.single().path)
        assertTrue(r.context().contains("2: fun error()"))
    }
    @Test fun missingAndAmbiguousFileNeverSubstitute() {
        val a=FastContext.Candidate("a/Main.kt") { "fun main() {}" }
        val b=FastContext.Candidate("b/Main.kt") { "fun main() {}" }
        assertTrue(FastContext.search("fix Main.kt",listOf(a,b)).explicitMissing.isNotEmpty())
        assertTrue(FastContext.search("fix Other.kt",listOf(a,b)).hits.isEmpty())
    }
    @Test fun secretsExcludedAndReadBounded() {
        val result=FastContext.search("read secrets.json",listOf(FastContext.Candidate("secrets.json") { error("must not read") }))
        assertTrue(result.explicitMissing.isNotEmpty())
        assertEquals(65536,FastContext.readBounded(java.io.ByteArrayInputStream(ByteArray(90000){65})).length)
    }
    @Test fun simpleQuestionsSkipPlanning() {
        assertTrue(FastContext.direct("Apa itu Kotlin?"))
        assertTrue(FastContext.direct("Write a Python sorting algorithm"))
        assertFalse(FastContext.direct("Explain Main.kt"))
    }
    @Test fun chatPreservesCodeAndOldRows() {
        val root=Files.createTempDirectory("lola-chat-v2").toFile()
        try {
            val sessions=ChatSessions(root)
            val id=sessions.create("test",null)
            File(root,"$id/log.txt").writeText("user\tlegacy\n")
            val code="def hello():\n    print(\"你好\")\n\t# tab"
            sessions.append(id,ChatMessage("assistant",code))
            assertEquals("legacy",sessions.load(id)[0].content)
            assertEquals(code,sessions.load(id)[1].content)
            val works=WorksStore(File(root,"works"))
            val wid=works.createWork("test")
            val f=File(root,"source").apply{writeText(code)}
            works.addFile(wid,f,"hello.py")
            assertEquals("hello.py",works.files(wid).single().filename)
        } finally { root.deleteRecursively() }
    }
}
