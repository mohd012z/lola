package com.msa.lola.inspector

import org.junit.Assert.*
import org.junit.Test

class ResultInspectorTest {
    private val inspector = ResultInspector()

    @Test fun blankOutputRejected() {
        assertEquals(InspectionDecision.REJECT, inspector.inspect(" ", false).decision)
    }

    @Test fun missingEvidenceHeld() {
        assertEquals(InspectionDecision.HOLD, inspector.inspect("answer", true).decision)
    }

    @Test fun verifiedEvidenceAccepted() {
        assertEquals(
            InspectionDecision.ACCEPT,
            inspector.inspect("answer", true, listOf(EvidenceRecord("manual", "page 3", true))).decision,
        )
    }
}
