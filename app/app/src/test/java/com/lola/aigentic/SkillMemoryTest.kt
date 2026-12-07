package com.lola.aigentic
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class SkillMemoryTest {
    @Test fun retrieveMatchingOldMessage() {
        val h=listOf(ChatMessage("user","Database schema customers"),ChatMessage("assistant","unrelated"),ChatMessage("user","recent one"),ChatMessage("assistant","recent two"),ChatMessage("user","recent three"))
        val got=SkillMemory.retrieve("repair customers",h)
        assertEquals(h[0],got.first())
        assertEquals(4,got.size)
    }
    @Test fun noUnrelatedOldMessage() {
        val h=(1..8).map { ChatMessage("user","message number $it") }
        assertEquals(h.takeLast(3),SkillMemory.retrieve("hello",h))
    }
    @Test fun skillPersistenceAndRoleIsolation() {
        val root=Files.createTempDirectory("skill").toFile()
        try {
            SkillMemory.save(root,"CODE","Use Kotlin")
            assertTrue(SkillMemory.decorate(root,"CODE","system").contains("Use Kotlin"))
            assertFalse(SkillMemory.decorate(root,"CHAT","system").contains("Use Kotlin"))
        } finally { root.deleteRecursively() }
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsUnknownRole() {
        SkillMemory.note(java.io.File("."),"../invalid")
    }
    @Test fun routeExtraLanguages() {
        assertEquals("CODE",ModelRoles.classify("write Rust"))
        assertEquals("CODE",ModelRoles.classify("C++ function"))
    }
}
