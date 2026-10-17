package com.msa.lola.engine

/**
 * The terminal state of an agent run. `status` mirrors the codebase's
 * string-evidence convention (see `GenerateResult.evidenceState`):
 *  - `"DONE"`      — the model produced a final text answer (zero tool calls).
 *  - `"MAX_ROUNDS"`— the model kept calling tools and used up [maxRounds]
 *                   without a final answer; [text] is the last assistant text
 *                   (possibly empty) so the caller can decide how to surface it.
 *  - `"CANCELLED"` — a Stop reached the loop ([Cancellation.cancelled]) or the
 *                   transport reported the request cancelled.
 */
data class ToolAgentResult(
    val text: String,
    val status: String,
    val rounds: Int,
    val toolCalls: List<ToolCall>,
    val transcript: List<ChatMessage>,
)

/**
 * P-tool-agent — the execute-and-retry loop over an [AIProvider] + a
 * [ToolRegistry] (the "agent" half of the tool-calling contract; #203 was the
 * engine half).
 *
 * One round: send the FULL message array (system + user + the assistant
 * tool-call messages + the `tool` result messages accumulated so far) to the
 * provider with the registry's specs. If the model returns text and NO tool
 * calls, the run is DONE. If it returns tool calls, each is executed against
 * the registry, the results are appended as `role:"tool"` messages (bound by
 * `tool_call_id`), and the loop goes again so the model can use the results.
 *
 * The "retry" is done by the MODEL, not by blind re-calls: a failed tool (unknown
 * name, bad arguments, handler exception) is fed back as an error string the
 * model can correct on the next round. The loop is bounded by [maxRounds] and
 * honours a [Cancellation] token between rounds, so it cannot spin forever or
 * outlive a Stop.
 *
 * Deterministic given the provider (tests inject a scripted [AIProvider]); no
 * Android, no network, no global state.
 */
class ToolCallAgent(private val maxRounds: Int = 8, private val maxToolCalls: Int = 32) {
    init {
        require(maxRounds >= 1) { "maxRounds must be >= 1" }
        require(maxToolCalls >= 1) { "maxToolCalls must be >= 1" }
    }

    suspend fun run(
        prompt: String,
        provider: AIProvider,
        registry: ToolRegistry,
        system: String? = null,
        cancellation: Cancellation = Cancellation.NONE,
        onEvent: (suspend (AgentEvent) -> Unit)? = null,
    ): ToolAgentResult {
        require(prompt.isNotBlank()) { "prompt must not be blank" }
        val messages = mutableListOf<ChatMessage>()
        system?.takeIf { it.isNotBlank() }?.let { messages.add(ChatMessage("system", it)) }
        messages.add(ChatMessage("user", prompt))

        val allToolCalls = mutableListOf<ToolCall>()
        var lastText = ""
        var status = "DONE"
        var rounds = 0
        var executedToolCalls = 0

        for (round in 1..maxRounds) {
            if (cancellation.cancelled) {
                status = "CANCELLED"
                break
            }
            // Phase A: live progress so a UI can show "round N" while the loop
            // runs over the network (null = no-op, byte-for-byte prior behavior).
            onEvent?.invoke(AgentEvent(phase = "ROUND", round = round))
            val r: GenerateResult = try {
                provider.generate(
                    GenerateRequest(
                        prompt = prompt,
                        messages = messages.toList(),
                        tools = registry.specs(),
                    ),
                    cancellation,
                )
            } catch (e: Cancelled) {
                status = "CANCELLED"
                break
            } catch (e: java.util.concurrent.CancellationException) {
                status = "CANCELLED"
                break
            }
            if (cancellation.cancelled) { status = "CANCELLED"; break }
            rounds = round
            lastText = r.text
            if (r.toolCalls.isEmpty()) {
                // A final text answer: the model is done.
                status = "DONE"
                messages.add(ChatMessage("assistant", lastText))
                break
            }
            // The model asked for tools: record its (possibly empty) text plus
            // the calls, run each, and feed the results back as tool messages.
            messages.add(ChatMessage("assistant", lastText, toolCalls = r.toolCalls))
            for (call in r.toolCalls) {
                if (executedToolCalls >= maxToolCalls) {
                    status = "TOOL_BUDGET_EXCEEDED"
                    break
                }
                if (cancellation.cancelled) { status = "CANCELLED"; break }
                onEvent?.invoke(
                    AgentEvent(phase = "TOOL_CALL", round = round, tool = call.name,
                        detail = "requested"),
                )
                if (cancellation.cancelled) { status = "CANCELLED"; break }
                val exec = try {
                    registry.execute(call.name, call.arguments, cancellation)
                } catch (e: Cancelled) {
                    status = "CANCELLED"
                    break
                } catch (e: java.util.concurrent.CancellationException) {
                    status = "CANCELLED"
                    break
                }
                executedToolCalls++
                allToolCalls.add(call)
                if (cancellation.cancelled) { status = "CANCELLED"; break }
                messages.add(ChatMessage("tool", exec.output, toolCallId = call.id))
                onEvent?.invoke(
                    AgentEvent(phase = "TOOL_RESULT", round = round, tool = call.name,
                        detail = if (exec.ok) "ok(${exec.output.length} chars)" else "error: ${exec.error}"),
                )
            }
            // If that was the last allowed round and there was no final answer,
            // flag it so the caller knows the model didn't conclude on its own.
            if (status == "CANCELLED" || status == "TOOL_BUDGET_EXCEEDED") break
            if (round == maxRounds) {
                status = "MAX_ROUNDS"
            }
        }

        return ToolAgentResult(
            text = lastText,
            status = status,
            rounds = rounds,
            toolCalls = allToolCalls,
            transcript = messages.toList(),
        )
    }
}
