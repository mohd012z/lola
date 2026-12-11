package com.lola.aigentic
import org.junit.Assert.*
import org.junit.Test
class DeviceDiagnosticTest {
    @Test fun statusIsNotModelInference() {
        assertEquals("observed",FastLocal.answer("test daily chat"){"observed"})
        assertEquals("observed",FastLocal.answer("test chat asisstan"){"observed"})
        assertTrue(FastLocal.isModelProbe("test after load gguf"))
        assertNull(FastLocal.answer("/model-test"){"not a status"})
        assertFalse(FastLocal.isModelProbe("test my Kotlin code"))
    }
    @Test fun ggufOnlyWorkspaceIsNotSourceCode() {
        val result=WorkspaceStatus.report(listOf("model.gguf"),0)
        assertTrue(result.contains("source candidates: 0"))
        assertTrue(result.contains("GGUF model files: 1"))
        assertTrue(result.contains("not source code"))
        assertTrue(WorkspaceStatus.requested("test work after load folder gguf"))
    }
    @Test fun sourceOverviewDoesNotRequireDetectedSymbol() {
        val r=FastContext.search("code analisys",listOf(FastContext.Candidate("script.py"){"print('hello')"}))
        assertEquals("script.py",r.hits.single().path)
    }
}
