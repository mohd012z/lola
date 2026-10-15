package com.msa.lola.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeDraftStoreTest {
    @Test fun submitStoresDraftWithInjectedClock() {
        var now = 1000L
        val store = CodeDraftStore { now }
        val d = store.submit("Demo.kt", "fun main() {}")
        assertEquals("Demo.kt", d.path)
        assertEquals("fun main() {}", d.replacement)
        assertEquals(1000L, d.sentAt)
        assertTrue(store.has())
        assertEquals(d, store.current())
    }

    @Test fun defaultClockMonotonicAndPositive() {
        val store = CodeDraftStore()
        val d = store.submit("A.kt", "x")
        assertTrue(d.sentAt > 0L)
    }

    @Test fun submitReplacesPreviousDraft() {
        val store = CodeDraftStore { 1L }
        store.submit("A.kt", "old")
        val d = store.submit("B.kt", "new")
        assertEquals("B.kt", d.path)
        assertEquals("B.kt", store.current()?.path)
        assertEquals("new", store.current()?.replacement)
        assertNull(store.current()?.path?.takeIf { it == "A.kt" })
    }

    @Test fun clearConsumesDraft() {
        val store = CodeDraftStore { 1L }
        store.submit("A.kt", "x")
        assertTrue(store.has())
        store.clear()
        assertFalse(store.has())
        assertNull(store.current())
        // clear is idempotent
        store.clear()
        assertFalse(store.has())
    }

    @Test fun rejectsBlankPath() {
        val store = CodeDraftStore { 1L }
        try {
            store.submit("  ", "x")
            throw AssertionError("blank path must be rejected")
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertFalse(store.has())
    }

    @Test fun rejectsEmptyReplacement() {
        val store = CodeDraftStore { 1L }
        try {
            store.submit("A.kt", "")
            throw AssertionError("empty replacement must be rejected")
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertFalse(store.has())
    }
}
