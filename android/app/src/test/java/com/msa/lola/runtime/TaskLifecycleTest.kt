package com.msa.lola.runtime

import org.junit.Assert.*
import org.junit.Test

class TaskLifecycleTest {
    @Test fun successfulLifecycle() {
        val task = TaskLifecycle()
        assertTrue(task.transition(TaskPhase.ADMITTED))
        assertTrue(task.transition(TaskPhase.PLANNING))
        assertTrue(task.transition(TaskPhase.RUNNING))
        assertTrue(task.transition(TaskPhase.VERIFYING))
        assertTrue(task.transition(TaskPhase.COMPLETED))
        assertFalse(task.transition(TaskPhase.RUNNING))
    }

    @Test fun cancellationCannotBeOverwritten() {
        val task = TaskLifecycle()
        assertTrue(task.transition(TaskPhase.CANCELLED))
        assertFalse(task.transition(TaskPhase.COMPLETED))
        assertEquals(TaskPhase.CANCELLED, task.phase)
    }
}
