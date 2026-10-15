package com.msa.lola.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class OfflineCodeIndexerTest {
    @Test fun indexesCodeAndFindsLineNumbers() {
        val root = Files.createTempDirectory("lola-index").toFile()
        try {
            java.io.File(root, "Main.kt").writeText("fun main() {\n println(\"LOLA\")\n}\n")
            java.io.File(root, "notes.txt").writeText("LOLA")
            val index = OfflineCodeIndexer().scan(root, "LOLA")
            assertEquals(1, index.files.size)
            assertEquals("Main.kt", index.files.single().path)
            assertEquals("Kotlin", index.files.single().language)
            assertEquals(1, index.hits.size)
            assertEquals(2, index.hits.single().line)
            assertEquals(64, index.files.single().sha256.length)
        } finally { root.deleteRecursively() }
    }

    @Test fun skipsBuildOutputsAndSecrets() {
        val root = Files.createTempDirectory("lola-secret").toFile()
        try {
            java.io.File(root, ".env").writeText("PRIVATE=secret")
            java.io.File(root, "local.properties").writeText("sdk.dir=secret")
            java.io.File(root, "build").mkdir()
            java.io.File(root, "build/generated.kt").writeText("secret")
            java.io.File(root, "Good.py").writeText("print('ok')")
            val result = OfflineCodeIndexer().scan(root, "secret")
            assertEquals(listOf("Good.py"), result.files.map { it.path })
            assertTrue(result.hits.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun respectsFileAndSearchLimits() {
        val root = Files.createTempDirectory("lola-limit").toFile()
        try {
            java.io.File(root, "a.kt").writeText("alpha\nalpha\n")
            java.io.File(root, "b.kt").writeText("alpha")
            val result = OfflineCodeIndexer(maxFiles = 1, maxHits = 1).scan(root, "alpha")
            assertEquals(1, result.files.size)
            assertEquals(1, result.hits.size)
            assertTrue(result.skipped >= 1)
        } finally { root.deleteRecursively() }
    }

    @Test fun refusesSymlinkedFilesWhenSupported() {
        val root = Files.createTempDirectory("lola-link").toFile()
        val outside = Files.createTempFile("lola-outside", ".kt")
        try {
            outside.toFile().writeText("outside secret")
            val linked = root.toPath().resolve("linked.kt")
            val created = runCatching { Files.createSymbolicLink(linked, outside) }.isSuccess
            if (created) {
                val result = OfflineCodeIndexer().scan(root, "secret")
                assertFalse(result.files.any { it.path == "linked.kt" })
            }
        } finally {
            root.deleteRecursively()
            Files.deleteIfExists(outside)
        }
    }
}
