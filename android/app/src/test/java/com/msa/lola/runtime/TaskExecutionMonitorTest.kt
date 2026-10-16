package com.msa.lola.runtime

import com.msa.lola.inspector.InspectionDecision
import org.junit.Assert.*
import org.junit.Test

class TaskExecutionMonitorTest {
    @Test fun completedResponseWithoutSourceEvidenceIsHeldNotCertified() {
        val m = TaskExecutionMonitor(now = { 100L })
        m.begin("one", "chat")
        assertEquals(TaskPhase.RUNNING, m.phase("one"))
        val report = m.inspect("one", "provisional answer", needsEvidence = true)
        assertEquals(InspectionDecision.HOLD, report.decision)
        m.finish("one", "DONE")
        assertEquals(TaskPhase.COMPLETED, m.phase("one"))
        assertEquals(listOf("CREATED", "ADMITTED", "RUNNING", "VERIFYING", "INSPECTION", "COMPLETED"),
            m.events("one").map { it.stage })
        assertTrue(m.events("one").all { it.timestampMs == 100L })
    }

    @Test fun rejectedEmptyOutputIsNotDeclaredCompleted() {
        val m = TaskExecutionMonitor()
        m.begin("bad", "agent")
        assertEquals(InspectionDecision.REJECT, m.inspect("bad", " ", false).decision)
        m.finish("bad", "DONE")
        assertEquals(TaskPhase.REJECTED, m.phase("bad"))
    }

    @Test fun stoppedTaskCannotBeOverwrittenByLateCompletion() {
        val m = TaskExecutionMonitor()
        m.begin("stop", "chat")
        m.stopRequested("stop")
        m.finish("stop", "CANCELLED")
        m.finish("stop", "DONE")
        assertEquals(TaskPhase.CANCELLED, m.phase("stop"))
        assertEquals(1, m.events("stop").count { it.stage == "STOP_REQUESTED" })
    }

    @Test fun eventsNeverStoreAnswerContent() {
        val m = TaskExecutionMonitor()
        m.begin("private", "chat")
        m.inspect("private", "secret document content", true)
        m.finish("private", "DONE")
        assertFalse(m.events("private").toString().contains("secret document"))
    }
}
