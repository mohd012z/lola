package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PatchPreviewTest {
    @Test fun uniqueAnchorProducesDiffWithoutWriting() {
        val root=Files.createTempDirectory("patch-preview").toFile()
        try {
            val src=File(root,"Demo.kt").apply { writeText("fun f() {\n    println(1)\n}\n") }
            val snapshot=PatchPreview.snapshot("Demo.kt",src)
            val proposal=PatchPreview.parse("""{"path":"Demo.kt","before":"    println(1)","after":"    println(2)"}""")
            val diff=PatchPreview.render(snapshot,proposal)
            assertTrue(diff.contains("@@ -2,1 +2,1 @@"))
            assertTrue(diff.contains("-    println(1)\n+    println(2)"))
            assertTrue(diff.contains("not applied"))
            assertEquals(snapshot.text,src.readText())
        } finally { root.deleteRecursively() }
    }
    @Test(expected=IllegalArgumentException::class) fun wrongFileRejected() {
        PatchPreview.render(PatchPreview.Snapshot("A.kt","x\n","hash"),PatchPreview.Proposal("B.kt","x","y"))
    }
    @Test(expected=IllegalArgumentException::class) fun duplicateAnchorRejected() {
        PatchPreview.render(PatchPreview.Snapshot("A.kt","x\nx\n","hash"),PatchPreview.Proposal("A.kt","x","y"))
    }
    @Test(expected=IllegalArgumentException::class) fun partialLineRejected() {
        PatchPreview.render(PatchPreview.Snapshot("A.kt","val x = 1\n","hash"),PatchPreview.Proposal("A.kt","1","2"))
    }
    @Test fun explicitRequestRequired() {
        assertTrue(PatchPreview.requested("preview patch Demo.kt"))
        assertFalse(PatchPreview.requested("what is a patch?"))
    }
}
