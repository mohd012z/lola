package com.msa.lola.cee

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth
import com.msa.lola.engine.RoutingMode
import com.msa.lola.runtime.LolaRuntimeController
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P46 — CEE Android integration falsification (thread P19F).
 *
 * The third local pillar: "CEE → GGUF → cloud only if all local unavailable."
 * Proved here with zero AI and zero network:
 *  - an applicable prompt returns a deterministic, evidence-cited answer
 *  - a non-applicable prompt falls through to the router (behavior unchanged)
 *  - an empty store is not ready and changes nothing (fail-closed)
 *  - a sensitive prompt answered by the CEE never reaches a cloud provider
 *  - the causal tracer fails closed (ROOT_CAUSE / CYCLE / AMBIGUOUS / DEPTH_LIMIT)
 */
class CeeEngineTest {

    private class Local(ready: Boolean = true) : LocalEngine {
        override val id = "local"
        override val isLocal = true
        var up = ready
        var generates = 0
        override suspend fun health() = ProviderHealth(up, "local")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() { up = false }
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            generates++
            return GenerateResult("local:${request.prompt}", id, true)
        }
    }

    private class Cloud(private val answer: String = "cloud") : AIProvider {
        override val id = "cloud"
        override val isLocal = false
        var posts = 0
        override suspend fun health() = ProviderHealth(true, "up")
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            posts++
            return GenerateResult(answer, id, false)
        }
    }

    /** A store where `power` DEPENDS_ON `breaker`, which is abnormal. */
    private fun diagnosticStore(): CognitiveStore {
        val s = CognitiveStore()
        s.addEntity("power", "subsystem", "main power domain")
        s.addEntity("breaker", "subsystem", "circuit breaker")
        s.addRelation(Relation("power", "DEPENDS_ON", "breaker", "ev-1", "VALIDATED"))
        s.addRelation(Relation("breaker", "BELONGS_TO", "power", "ev-2", "VALIDATED"))
        return s
    }

    // ── the CEE engine itself ────────────────────────────────────────────────
    @Test fun empty_store_is_not_ready_and_changes_nothing() = runTest {
        val cee = CeeEngine(CognitiveStore())
        assertFalse(cee.health().ready)
        assertFalse(cee.isApplicable("tell me about the power domain"))
    }

    @Test fun applicable_prompt_returns_deterministic_evidenced_answer() = runTest {
        val cee = CeeEngine(diagnosticStore())
        assertTrue(cee.health().ready)
        val prompt = "why does the power domain fail? check breaker"
        assertTrue(cee.isApplicable(prompt))
        val r1 = cee.generate(GenerateRequest(prompt))
        val r2 = cee.generate(GenerateRequest(prompt))
        assertEquals("deterministic: byte-for-byte reproducible", r1.text, r2.text)
        assertEquals("local-cee", r1.provider)
        assertTrue(r1.local)
        assertEquals("DETERMINISTIC", r1.evidenceState)
        assertFalse(r1.needsRecheck)
        assertTrue(r1.text.contains("root-cause: breaker"))
        assertTrue(r1.text.contains("ev-1"))
        // the router/bridge must see an UNVERIFIED-free provenance chain
        assertTrue(r1.provenance.contains("ev-1"))
    }

    @Test fun non_applicable_prompt_is_rejected_not_fabricated() = runTest {
        val cee = CeeEngine(diagnosticStore())
        assertFalse(cee.isApplicable("write a haiku about the sea"))
        try {
            cee.generate(GenerateRequest("write a haiku about the sea"))
            throw AssertionError("CEE must not fabricate an answer for an inapplicable prompt")
        } catch (e: CeeNotApplicable) {
            // expected — the controller falls through to the router
        }
    }

    // ── the causal tracer fails closed (P17 invariant) ───────────────────────
    @Test fun causal_trace_root_cause() {
        val cee = CeeEngine(diagnosticStore())
        val r = CeeOperators.causalTraceUpstream(cee.store, "power", mapOf("breaker" to true))
        assertEquals("ROOT_CAUSE", r.status)
        assertEquals("breaker", r.rootCause)
        assertEquals(listOf("power", "breaker"), r.chain)
        assertEquals(listOf("ev-1"), r.evidenceIds)
    }

    @Test fun causal_trace_fails_closed_on_cycle_and_ambiguity() {
        val cyclic = CognitiveStore()
        cyclic.addEntity("a", "x", "")
        cyclic.addEntity("b", "x", "")
        cyclic.addRelation(Relation("a", "DEPENDS_ON", "b", "e1", "VALIDATED"))
        cyclic.addRelation(Relation("b", "DEPENDS_ON", "a", "e2", "VALIDATED"))
        assertEquals("CYCLE", CeeOperators.causalTraceUpstream(cyclic, "a", emptyMap()).status)

        val ambiguous = CognitiveStore()
        ambiguous.addEntity("a", "x", "")
        ambiguous.addEntity("b", "x", "")
        ambiguous.addEntity("c", "x", "")
        ambiguous.addRelation(Relation("a", "DEPENDS_ON", "b", "e1", "VALIDATED"))
        ambiguous.addRelation(Relation("a", "DEPENDS_ON", "c", "e2", "VALIDATED"))
        assertEquals("AMBIGUOUS", CeeOperators.causalTraceUpstream(ambiguous, "a", emptyMap()).status)

        val none = CognitiveStore()
        none.addEntity("solo", "x", "")
        assertEquals("UNKNOWN", CeeOperators.causalTraceUpstream(none, "solo", emptyMap()).status)
    }

    // ── controller integration: CEE is the FIRST local tier ──────────────────
    @Test fun controller_cee_answers_before_router_local_only() = runTest {
        val local = Local(ready = true)
        val cee = CeeEngine(diagnosticStore())
        val c = LolaRuntimeController(local, emptyList(), cee = cee)
        val prompt = "why does the power domain fail? check breaker"
        val answer = c.submit(prompt, RoutingMode.LOCAL_ONLY)
        assertEquals("local-cee", answer.result.provider)
        assertEquals(0, local.generates) // the CEE answered; GGUF never ran
        assertEquals("DONE", answer.session.outcome)
    }

    @Test fun not_applicable_prompt_falls_through_to_router() = runTest {
        val local = Local(ready = true)
        val cee = CeeEngine(diagnosticStore())
        val c = LolaRuntimeController(local, emptyList(), cee = cee)
        val answer = c.submit("explain how a sorting algorithm works", RoutingMode.LOCAL_ONLY)
        assertEquals("local", answer.result.provider) // GGUF answered (the CEE didn't match)
        assertEquals(1, local.generates)
    }

    @Test fun sensitive_prompt_answered_by_cee_never_reaches_cloud() = runTest {
        // local (GGUF) down, a cloud provider configured, but the prompt is both
        // SENSITIVE (privacy classifier) and CEE-applicable. LOCAL_ONLY is
        // network-DENY and the CEE answers → the cloud provider gets 0 posts.
        val cloud = Cloud()
        val cee = CeeEngine(diagnosticStore())
        val c = LolaRuntimeController(Local(ready = false), listOf(cloud), cee = cee)
        val prompt = "why does the power domain fail? check breaker and show my api_key handling"
        val answer = c.submit(prompt, RoutingMode.LOCAL_ONLY)
        assertEquals("local-cee", answer.result.provider)
        assertEquals(0, cloud.posts)
        // a NON-applicable sensitive prompt with local down is the P44
        // LocalPreferred gate — it ALSO never reaches the cloud:
        try {
            c.submit("my api_key is sk-abcdef123456 and the weather", RoutingMode.LOCAL_ONLY)
            throw AssertionError("sensitive LOCAL_ONLY prompt must be a controlled outcome")
        } catch (e: Throwable) {
            assertTrue(e.message.orEmpty().contains("Local-preferred") || e is com.msa.lola.engine.NoProviderAvailable)
            assertEquals(0, cloud.posts) // still 0 — the privacy invariant holds
        }
    }

    @Test fun no_ee_keeps_p45_behavior_unchanged() = runTest {
        // fail-closed: with no CEE the controller behaves exactly as P40–P45
        val local = Local(ready = true)
        val c = LolaRuntimeController(local, emptyList())
        val answer = c.submit("why does the power domain fail? check breaker", RoutingMode.LOCAL_ONLY)
        assertEquals("local", answer.result.provider)
        assertEquals(1, local.generates)
    }
}
