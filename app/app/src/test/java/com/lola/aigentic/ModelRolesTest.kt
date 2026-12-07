package com.lola.aigentic
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
class ModelRolesTest {
    @Test fun routesCoding() { assertEquals("CODE", ModelRoles.classify("write Kotlin code")) }
    @Test fun routesReverseEngineering() { assertEquals("ANALYSIS", ModelRoles.classify("analyze APK and DEX")) }
    @Test fun routesChat() { assertEquals("CHAT", ModelRoles.classify("hello")) }
    @Test fun missingAssignmentUsesDefault() {
        val root=Files.createTempDirectory("roles").toFile()
        try { ModelStore.saveActiveModelId(root,"default"); assertEquals("default",ModelRoles.resolve(root,"CODE")) }
        finally { root.deleteRecursively() }
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsUnknownRole() {
        ModelRoles.resolve(java.io.File("."),"../invalid")
    }
}