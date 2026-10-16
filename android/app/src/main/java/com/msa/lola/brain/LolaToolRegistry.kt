package com.msa.lola.brain

import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ToolHandler
import com.msa.lola.engine.ToolRegistry
import com.msa.lola.engine.ToolSpec
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * Builds the REAL lola tools the cloud model can call in the agent loop (#205).
 *
 * This is what turns the generic [ToolCallAgent] into a lola agent: instead of
 * demo tools, the model can delegate work to lola's own capabilities.
 *
 *  - `local_answer` — ask the ON-DEVICE (offline GGUF) engine to answer or
 *    compute. The cloud model PLANS and the local model EXECUTES; the result is
 *    returned to the cloud. This is the privacy-aligned core of lola: the heavy
 *    reasoning can stay on the device even when the cloud is orchestrating.
 *    If the local engine isn't loaded/ready the tool returns a short reason
 *    (not a throw) so the model can react.
 *  - `recall` — recall the current bounded conversation memory (the
 *    [ConversationMemory] the brain already owns).
 *
 * Handlers are plain `fun` (no coroutines) and bridge to the suspend engine
 * with [runBlocking] — the same pattern [EngineProviderAdapter] uses, so the
 * JVM tests can drive them without a network.
 */
class LolaToolRegistry(
    private val localEngine: LocalEngine,
    private val memory: ConversationMemory,
) {
    fun build(): ToolRegistry = ToolRegistry().apply {
        register(
            ToolSpec(
                name = "local_answer",
                description = "Delegate a SELF-CONTAINED sub-question to the on-device (offline) engine. " +
                    "Use for arithmetic, factual recall, or focused text work. The question must stand " +
                    "alone — the local model does not see this conversation. Returns its text answer.",
                parameters = """{"type":"object","properties":{"question":{"type":"string","description":"A specific, self-contained question for the on-device engine."}},"required":["question"],"additionalProperties":false}""",
            ),
            ToolHandler { args ->
                val q = JSONObject(args).optString("question", "").trim()
                if (q.isEmpty()) {
                    "empty question"
                } else if (!runBlocking { localEngine.health().ready }) {
                    "local engine not ready"
                } else {
                    runBlocking { localEngine.generate(GenerateRequest(prompt = q), Cancellation.NONE).text }
                }
            },
        )
        register(
            ToolSpec(
                name = "recall",
                description = "Read the retained conversation memory (prior turns). " +
                    "Use when the request refers to earlier turns and you need the exact prior text. " +
                    "Returns the bounded memory as role:content lines.",
                parameters = """{"type":"object","properties":{"hint":{"type":"string","description":"A short label; unused for matching (the memory is positional)."}},"additionalProperties":false}""",
            ),
            ToolHandler { args ->
                val hint = JSONObject(args).optString("hint", "").trim().ifEmpty { "next" }
                memory.contextFor(hint)
            },
        )
    }
}
