package com.lola.aigentic
import org.junit.Assert.*
import org.junit.Test
class TestCommandTest {
    @Test fun noModelSelfTestDoesNotAskNativeStatus() {
        val output=FastLocal.answer("/test-local"){error("native status not required")}!!
        assertTrue(output.contains("5/5 checks passed"))
        assertTrue(output.contains("No GGUF or web calls"))
        assertEquals("status",FastLocal.answer("test chat without gguf"){"status"})
        assertTrue(FastLocal.isModelProbe("test chat with gguf"))
        assertNull(FastLocal.answer("/model-test"){error("not a status")})
    }
    @Test fun workspaceTestAliasIsInventory() {
        assertTrue(WorkspaceStatus.requested("test work with gguf folder"))
        assertTrue(WorkspaceStatus.requested("/work-status"))
    }
}
