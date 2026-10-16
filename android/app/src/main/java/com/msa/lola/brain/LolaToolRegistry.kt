package com.msa.lola.brain

import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ToolHandler
import com.msa.lola.engine.CancellableToolHandler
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
        registerCancellable(
            ToolSpec(
                name = "local_answer",
                description = "Ask the on-device (offline GGUF) LOLA engine to answer or compute something. Returns its text answer.",
                parameters = """{"type":"object","properties":{"question":{"type":"string"}},"required":["question"]}""",
            ),
            CancellableToolHandler { args, cancellation ->
                val q = JSONObject(args).optString("question", "").trim()
                if (q.isEmpty()) {
                    "empty question"
                } else if (!runBlocking { localEngine.health().ready }) {
                    "local engine not ready"
                } else {
                    runBlocking { localEngine.generate(GenerateRequest(prompt = q), cancellation).text }
                }
            },
        )
        register(
            ToolSpec(
                name = "recall",
                description = "Recall the current bounded conversation memory (prior turns).",
                parameters = """{"type":"object","properties":{"hint":{"type":"string"}}}""",
            ),
            ToolHandler { args ->
                val hint = JSONObject(args).optString("hint", "").trim().ifEmpty { "next" }
                memory.contextFor(hint)
            },
        )
    }
}
