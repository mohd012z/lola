package com.msa.lola.brain

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.AgentEvent
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.ChatMessage
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ToolCall
import com.msa.lola.engine.ToolCallAgent

/**
 * The outcome of a [BrainToolAgent] run.
 *  - `via`     — `"cloud"` (the injected cloud provider orchestrated the answer)
 *                or `"local"` (cloud unavailable, the on-device engine answered).
 *  - `status`  — the agent status: `DONE` / `MAX_ROUNDS` / `CANCELLED` for the
 *                cloud path; `DONE` / `LOCAL_DOWN` for the local path.
 *  - `rounds`  — how many provider rounds the cloud agent used (0 for local).
 *  - `toolCalls` — every tool the cloud model requested (empty for local).
 */
data class BrainToolAnswer(
    val text: String,
    val via: String,
    val status: String,
    val rounds: Int,
    val toolCalls: List<ToolCall>,
)

/**
 * Wires the #205 tool agent into lola's brain: the injected CLOUD provider
 * orchestrates the answer and can call lola's REAL tools ([LolaToolRegistry] —
 * `local_answer` delegates to the on-device engine, `recall` reads conversation
 * memory). This is the "cloud plans, local executes" shape that keeps lola's
 * privacy stance: even when the cloud is driving, the heavy reasoning can run
 * on the device, and the prompt the cloud sees is only what the user sent.
 *
 * Privacy invariant (LOCAL_ONLY): when the cloud provider is NOT ready, the
 * answer is served by the on-device engine directly — the prompt is never
 * silently uploaded (mirrors the IntelligenceRouter LOCAL_ONLY / LocalPreferred
 * behavior). A local-down + cloud-down run returns a `LOCAL_DOWN` status, not a
 * crash.
 *
 * Deterministic given the provider + engine (tests inject fakes); bounded and
 * cancellable (delegates to [ToolCallAgent]).
 */
class BrainToolAgent(
    private val cloud: AIProvider,
    private val local: LocalEngine,
    private val memory: ConversationMemory = ConversationMemory(),
    private val maxRounds: Int = 8,
) {
    init {
        require(maxRounds >= 1) { "maxRounds must be >= 1" }
    }

    /**
     * The agent run's privacy + execution decision. [forceLocal] (the
     * controller's PrivacyClassifier says Sensitive) short-circuits the
     * cloud-READY path so the prompt is answered on-device even when a cloud
     * provider is configured and healthy — mirroring what AUTO does for a
     * sensitive prompt (LocalPreferred), so the agent mode never uploads
     * more than the plain mode does.
     */
    suspend fun answer(
        prompt: String,
        cancellation: Cancellation = Cancellation.NONE,
        onEvent: (suspend (AgentEvent) -> Unit)? = null,
        forceLocal: Boolean = false,
    ): BrainToolAnswer {
        val clean = prompt.trim()
        require(clean.isNotEmpty()) { "prompt must not be blank" }

        if (forceLocal || !cloud.health().ready) {
            // LOCAL_ONLY fallback: cloud unavailable -> answer on-device, never
            // a silent upload.
            val localReady = local.health().ready
            if (!localReady) {
                onEvent?.invoke(AgentEvent(phase = "AGENT_DONE", detail = "LOCAL_DOWN"))
                return BrainToolAnswer("local engine not ready", "local", "LOCAL_DOWN", 0, emptyList())
            }
            onEvent?.invoke(AgentEvent(phase = "SERVE_LOCAL", detail = cloud.health().detail))
            val r = local.generate(GenerateRequest(prompt = clean), cancellation)
            onEvent?.invoke(AgentEvent(phase = "AGENT_DONE", detail = "DONE"))
            return BrainToolAnswer(r.text, "local", "DONE", 0, emptyList())
        }

        // Cloud ready: run the agent loop with lola's real tools. The cloud
        // plans; local_answer lets it delegate heavy work to the on-device engine.
        val agent = ToolCallAgent(maxRounds)
        // Phase B — answer quality: the planner previously flew on two thin
        // tool schemas and zero guidance. Now it gets (a) a short system
        // prompt telling it when to use each tool vs answer directly, and
        // (b) the retained conversation history as real messages[], so the
        // cloud has multi-turn context (recall still works for mid-loop).
        // The controller's Phase A fix remembers the current user turn
        // BEFORE calling answer(), so the last retained turn IS the current
        // prompt — drop it; ToolCallAgent appends the prompt as the final
        // user message, and we must not send it twice.
        val turns = memory.historyFor(clean)
        val prior = if (turns.lastOrNull()?.content == clean) turns.dropLast(1) else turns
        val history = prior.map { ChatMessage(role = it.role, content = it.content) }
        val res = agent.run(
            prompt = clean,
            provider = cloud,
            registry = LolaToolRegistry(local, memory).build(),
            system = AgentSystemPrompt.TEXT,
            cancellation = cancellation,
            onEvent = onEvent,
            history = history,
        )
        onEvent?.invoke(AgentEvent(phase = "AGENT_DONE", detail = res.status, round = res.rounds))
        return BrainToolAnswer(res.text, "cloud", res.status, res.rounds, res.toolCalls)
    }
}
