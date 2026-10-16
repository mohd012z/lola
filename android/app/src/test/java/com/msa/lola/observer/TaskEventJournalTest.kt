package com.msa.lola.observer

import org.junit.Assert.*
import org.junit.Test

class TaskEventJournalTest {
    @Test fun boundedAndScoped() {
        val journal = TaskEventJournal(2)
        journal.record(TaskEvent("a", "PLAN", "OK", 1, "runtime"))
        journal.record(TaskEvent("b", "PLAN", "OK", 2, "runtime"))
        journal.record(TaskEvent("a", "DONE", "OK", 3, "runtime"))
        assertEquals(2, journal.snapshot().size)
        assertEquals(1, journal.snapshot("a").size)
        assertEquals("DONE", journal.snapshot("a").single().stage)
    }
}
