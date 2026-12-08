package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

/**
 * Pure-JVM tests for the folder-reference traversal core (the security-
 * relevant rules: caps, traversal rejection, path resolution). The Android
 * layer adapts DocumentFile onto [FolderRef.Resolver].
 */
class FolderRefTest {

    // --- fake resolver tree ------------------------------------------------

    private class Node(
        override val name: String?,
        val folder: Boolean,
        val size: Long = 0,
        val kids: List<Node> = emptyList()
    ) : FolderRef.Resolver {
        override val isFolder get() = folder
        override val isFile get() = !folder
        override val uri get() = name
        override fun children(): List<FolderRef.Resolver> = kids
        override fun child(n: String): FolderRef.Resolver? = kids.firstOrNull { it.name == n }
        override fun sizeBytes(): Long = size
    }

    private fun tree(): Node = Node("root", folder = true, kids = listOf(
        Node("a.txt", false, 5),
        Node("b", true, kids = listOf(
            Node("c.txt", false, 7),
            Node("d", true, kids = listOf(Node("e.txt", false, 9)))
        )),
        Node("hidden..", false, 1)   // dot in name: listed, but traversal via it is fine
    ))

    @Test
    fun `lists files with folder-relative paths`() {
        val files = FolderRef.list(tree())
        assertEquals(setOf("a.txt", "b/c.txt", "b/d/e.txt"), files.map { it.path }.toSet())
        val a = files.first { it.path == "a.txt" }
        assertEquals(5L, a.sizeBytes)
    }

    @Test
    fun `resolves a nested path to its file`() {
        val node = FolderRef.resolve(tree(), "b/d/e.txt")
        assertEquals("e.txt", node.name)
        assertEquals(9L, node.sizeBytes())
    }

    @Test
    fun `resolve rejects traversal segments`() {
        val t = tree()
        for (bad in listOf("../a.txt", "b/../../a.txt", "a.txt/..")) {
            try {
                FolderRef.resolve(t, bad)
                fail("expected rejection for $bad")
            } catch (e: FolderRef.RefError) { }
        }
    }

    @Test
    fun `resolve rejects missing and non-file paths`() {
        val t = tree()
        try { FolderRef.resolve(t, "nope.txt"); fail("missing") } catch (e: FolderRef.RefError) { }
        try { FolderRef.resolve(t, "b"); fail("dir") } catch (e: FolderRef.RefError) {
            assertEquals("not a file: b", e.message)
        }
        try { FolderRef.resolve(t, "  "); fail("empty") } catch (e: FolderRef.RefError) { }
    }

    @Test
    fun `depth cap stops recursion`() {
        val deep = Node("root", true, kids = listOf(
            Node("l1", true, kids = listOf(
                Node("l2", true, kids = listOf(
                    Node("l3", true, kids = listOf(Node("l4.txt", false, 1)))
                ))
            ))
        ))
        // An explicit small traversal budget must still be enforced.
        val path = "l1/l2/l3/l4.txt"
        assertTrue(FolderRef.list(deep, depth = 3).none { it.path == path })
        assertTrue(FolderRef.list(deep).any { it.path == path })
    }

    @Test
    fun `default depth cap enforces actual boundary`() {
        assertEquals(64, FolderRef.MAX_DEPTH)
        fun chain(depth: Int): Node {
            val kids = mutableListOf(Node("at-$depth.txt", false, 1))
            if (depth <= FolderRef.MAX_DEPTH) kids.add(chain(depth + 1))
            return Node(if (depth == 1) "root" else "d$depth", true, kids = kids)
        }
        val files = FolderRef.list(chain(1))
        assertEquals(FolderRef.MAX_DEPTH, files.size)
        assertTrue(files.any { it.path.endsWith("at-" + FolderRef.MAX_DEPTH + ".txt") })
        assertTrue(files.none { it.path.endsWith("at-" + (FolderRef.MAX_DEPTH + 1) + ".txt") })
    }

    @Test
    fun `entry cap bounds the list`() {
        val many = Node("root", true, kids = (1..(FolderRef.MAX_ENTRIES + 50))
            .map { Node("f$it.txt", false, 1) })
        val files = FolderRef.list(many)
        assertTrue(files.size <= FolderRef.MAX_ENTRIES)
        assertEquals(FolderRef.MAX_ENTRIES, files.size)
    }

    @Test
    fun `null and traversal names are skipped in listing`() {
        val weird = Node("root", true, kids = listOf(
            Node(null, false, 1),
            Node("..", false, 1),
            Node(".", false, 1),
            Node("ok.txt", false, 2)
        ))
        val files = FolderRef.list(weird)
        assertEquals(listOf("ok.txt"), files.map { it.path })
    }
}
