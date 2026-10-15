package com.msa.lola.coding

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class SafeCodePatchTest {
    @Test fun approvedPatchCanRollback() {
        val root = Files.createTempDirectory("lola-patch").toFile()
        try {
            val file = java.io.File(root, "Demo.kt")
            file.writeText("old")
            val patch = SafeCodePatch(root)
            val proposal = patch.propose("Demo.kt", "new")
            assertEquals("old", file.readText())
            val receipt = patch.applyApproved(proposal, true)
            assertEquals("new", file.readText())
            patch.rollback(receipt, true)
            assertEquals("old", file.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun noWriteWithoutApproval() {
        val root = Files.createTempDirectory("lola-patch").toFile()
        try {
            val file = java.io.File(root, "Demo.kt")
            file.writeText("old")
            val patch = SafeCodePatch(root)
            val proposal = patch.propose("Demo.kt", "new")
            assertThrows(IllegalArgumentException::class.java) { patch.applyApproved(proposal, false) }
            assertEquals("old", file.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun staleProposalFailsClosed() {
        val root = Files.createTempDirectory("lola-patch").toFile()
        try {
            val file = java.io.File(root, "Demo.kt")
            file.writeText("old")
            val patch = SafeCodePatch(root)
            val proposal = patch.propose("Demo.kt", "new")
            file.writeText("changed")
            assertThrows(IllegalArgumentException::class.java) { patch.applyApproved(proposal, true) }
            assertEquals("changed", file.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun traversalAndSecretNamesRejected() {
        val root = Files.createTempDirectory("lola-patch").toFile()
        try {
            java.io.File(root, "local.properties").writeText("private")
            val patch = SafeCodePatch(root)
            assertThrows(IllegalArgumentException::class.java) { patch.propose("../outside.kt", "bad") }
            assertThrows(IllegalArgumentException::class.java) { patch.propose("local.properties", "bad") }
        } finally { root.deleteRecursively() }
    }

    @Test fun symlinkCannotEscapeWorkspace() {
        val root = Files.createTempDirectory("lola-patch").toFile()
        val outside = Files.createTempFile("outside", ".kt")
        try {
            outside.toFile().writeText("secret")
            Files.createSymbolicLink(java.io.File(root, "Link.kt").toPath(), outside)
            val patch = SafeCodePatch(root)
            assertThrows(IllegalArgumentException::class.java) { patch.propose("Link.kt", "bad") }
        } finally { root.deleteRecursively(); Files.deleteIfExists(outside) }
    }
}
