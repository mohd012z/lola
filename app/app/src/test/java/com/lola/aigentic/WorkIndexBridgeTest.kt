package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class WorkIndexBridgeTest {
    @Test fun closedBridgeRejectsRebuildAndKeepsState() {
        val root = Files.createTempDirectory("work-index-close").toFile()
        try {
            val index = WorkIndexBridge(root)
            index.close()
            index.close()
            assertFalse(index.rebuild("work-a"))
            assertEquals("NOT_INDEXED", index.state("work-a").phase)
        } finally { root.deleteRecursively() }
    }

    @Test fun closeClearsPreviouslyIndexedSearchResults() {
        val root = Files.createTempDirectory("work-index-close-clear").toFile()
        try {
            val folder = root.resolve("work-a").apply { mkdirs() }
            folder.resolve("a".repeat(64) + ".txt").writeText("SOURCE: content://a/doc.pdf\nPAGE 1\nPrivate document marker\n")
            val index = WorkIndexBridge(root)
            try {
                assertTrue(index.rebuild("work-a"))
                val deadline = System.nanoTime() + 5_000_000_000L
                while (index.state("work-a").phase == "INDEXING" && System.nanoTime() < deadline) Thread.sleep(10)
                assertEquals("READY", index.state("work-a").phase)
                assertTrue(index.search("work-a", "marker").contains("Private document marker"))
            } finally { index.close() }
            assertFalse(index.search("work-a", "marker").contains("Private document marker"))
            assertFalse(index.rebuild("work-a"))
        } finally { root.deleteRecursively() }
    }

    @Test fun invalidWorkIdRejectedAfterClose() {
        val root = Files.createTempDirectory("work-index-invalid").toFile()
        try {
            WorkIndexBridge(root).use { index ->
                assertTrue(runCatching { index.rebuild("../escape") }.isFailure)
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun workIsolationAndReindex() {
        val root = Files.createTempDirectory("work-index-test").toFile()
        try {
            val a = root.resolve("work-a").apply { mkdirs() }
            val b = root.resolve("work-b").apply { mkdirs() }
            a.resolve("a".repeat(64) + ".txt").writeText("SOURCE: content://a/manual.pdf\nPAGE 2\nCEET cabin training\n")
            b.resolve("b".repeat(64) + ".txt").writeText("SOURCE: content://b/manual.pdf\nPAGE 3\nEvacuation slide\n")
            WorkIndexBridge(root).use { index ->
                assertTrue(index.rebuild("work-a"))
                assertTrue(index.rebuild("work-b"))
                val deadline = System.nanoTime() + 5_000_000_000L
                while ((index.state("work-a").phase == "INDEXING" ||
                    index.state("work-b").phase == "INDEXING") && System.nanoTime() < deadline) Thread.sleep(10)
                assertEquals("READY", index.state("work-a").phase)
                assertEquals("READY", index.state("work-b").phase)
                assertTrue(index.search("work-a", "CEET").contains("page 2"))
                assertFalse(index.search("work-a", "Evacuation").contains("page 3"))
                assertTrue(index.search("work-b", "Evacuation").contains("page 3"))
                assertTrue(runCatching { index.search("../work-b", "CEET") }.isFailure)
                assertTrue(runCatching { index.rebuild("../work-b") }.isFailure)
            }
        } finally { root.deleteRecursively() }
    }
}
