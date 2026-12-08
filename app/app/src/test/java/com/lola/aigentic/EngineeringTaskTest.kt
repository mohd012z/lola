package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Known-answer regressions; no model is called and no provider claims are made. */
class EngineeringTaskTest {
    @Test fun locateDefinitionBeyondOldTwentyFourFileLimit() {
        val noise=(0 until 40).map { i -> FastContext.Candidate("A$i.kt"){ "fun irrelevant$i() = 1" } }
        val goal=FastContext.Candidate("ZBilling.kt"){ "fun calculateInvoice() = 9" }
        val result=FastContext.search("fix function calculateInvoice",noise+goal)
        assertEquals("ZBilling.kt",result.hits.first().path)
        assertEquals("calculateInvoice",result.hits.first().symbol)
        assertEquals(41,result.scanned)
        assertFalse(result.incomplete)
    }
    @Test fun boundedSearchDoesNotClaimFullCoverage() {
        val result=FastContext.search("find function absentSymbol",(0 until 110).map { i -> FastContext.Candidate("N$i.kt"){ "fun other$i() = 0" } })
        assertEquals(96,result.scanned)
        assertEquals(110,result.eligible)
        assertTrue(result.incomplete)
        assertTrue(result.hits.isEmpty())
    }
    @Test fun knownBugPatchProducesExactExpectedCopyAndOriginalUntouched() {
        val root=Files.createTempDirectory("lola-task").toFile()
        try {
            val src=File(root,"Calculator.py").apply { writeText("def add(a, b):\n    return a - b\n") }
            val snapshot=PatchPreview.snapshot("Calculator.py",src)
            val p=PatchPreview.parse("""{"path":"Calculator.py","before":"    return a - b","after":"    return a + b"}""")
            val modified=PatchPreview.applyToText(snapshot,p)
            assertEquals("def add(a, b):\n    return a + b\n",modified)
            val (id,copy)=WorksStore(File(root,"works")).createPatchedCopy(snapshot.path,modified)
            assertEquals(modified,File(copy.path).readText())
            assertEquals("Calculator.py",WorksStore(File(root,"works")).files(id).single().filename)
            assertEquals(snapshot.text,src.readText())
        } finally { root.deleteRecursively() }
    }
    @Test fun deletionKeepsOtherLinesUnchanged() {
        val s=PatchPreview.Snapshot("A.kt","a\nremove\nb\n","hash")
        assertEquals("a\nb\n",PatchPreview.applyToText(s,PatchPreview.Proposal("A.kt","remove","")))
    }
    @Test(expected=IllegalArgumentException::class) fun invalidJsonTypesRejected() {
        PatchPreview.parse("""{"path":"A.kt","before":23,"after":"x"}""")
    }
    @Test(expected=IllegalArgumentException::class) fun unexpectedFieldsRejected() {
        PatchPreview.parse("""{"path":"A.kt","before":"x","after":"y","command":"run"}""")
    }
    @Test fun saveIsExplicit() {
        assertFalse(PatchPreview.wantsCopy("preview patch A.kt"))
        assertTrue(PatchPreview.wantsCopy("create patched copy A.kt"))
        assertFalse(PatchPreview.wantsCopy("explain create patched copy A.kt"))
    }
}
