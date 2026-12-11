package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

class RuntimeRoutingRegressionTest {
    @Test fun fastPathNeedsNoModel() {
        assertEquals("4000", FastLocal.answer("125 × 32") { error("not status") })
        assertEquals("observed", FastLocal.answer("test jadi tak") { "observed" })
        assertNotNull(FastLocal.answer("hi") { error("not status") })
        assertNull(FastLocal.answer("Explain quantum mechanics") { error("not status") })
        assertNull(FastLocal.answer("hi explain my code") { error("not status") })
    }
    @Test fun strictEnvelopeDoesNotInventExecutorsOrProviders() {
        val e = Envelope.build(Envelope.RUNTIME_ANDROID, mapOf("tiny" to 100L), hasNetwork = true, runtimeStrict = true, externalEligible = false)
        assertEquals(listOf("L0","L8"), e.reachableLevels)
        val active = Envelope.build(Envelope.RUNTIME_ANDROID, mapOf("tiny" to 100L), activeModelId = "tiny", runtimeStrict = true, externalEligible = false)
        assertTrue("L5" in active.reachableLevels)
        assertFalse("L6" in active.reachableLevels)
    }
    @Test fun overviewCanFindSourceWithoutInventingFullAudit() {
        val r = FastContext.search("code analisys", listOf(FastContext.Candidate("Widget.kt") { "package sample\nfun widget() = 1\n" }))
        assertEquals("Widget.kt", r.hits.single().path)
        assertTrue(FastContext.prompt("code analisys",r).contains("bounded sample"))
        assertTrue(FastContext.search("fix Missing.kt",listOf(FastContext.Candidate("Widget.kt") { "fun widget() = 1" })).hits.isEmpty())
    }
    @Test fun cancellationPersistsBetweenNativeCalls() {
        val jobs = SessionJobs()
        val a = jobs.begin("chat")!!
        val b = jobs.begin("daily")!!
        assertTrue(jobs.cancel("chat"))
        assertTrue(a.cancelled)
        assertFalse(b.cancelled)
        jobs.finish(a)
        assertFalse(jobs.begin("chat")!!.cancelled)
    }
}
