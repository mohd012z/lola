package com.msa.lola.engine

import org.json.JSONObject

/**
 * Executes one tool's arguments and returns a string to feed back to the model.
 * A single-method (SAM) interface so a handler is just `{ argsJson -> "result" }`.
 * The engine layer stays free of coroutines/Android: handlers are plain `fun`.
 */
fun interface ToolHandler {
    fun invoke(argsJson: String): String
}

/**
 * The outcome of running a single tool call. `error` is non-null when the tool
 * could not run (unknown tool, malformed arguments, or the handler threw). On an
 * error the [output] is a short machine-readable string that is fed back to the
 * model so it can RECOVER (retry with corrected args, or answer from what it has)
 * — that is the "retry" half of execute-and-retry, done by the model rather than
 * by blind re-calls.
 */
data class ToolExecutionResult(
    val name: String,
    val output: String,
    val error: String? = null,
) {
    val ok: Boolean get() = error == null
}

/**
 * A named set of callable tools the model can invoke.
 *
 * Deterministic and dependency-free: a [ToolRegistry] is just a name -> (spec,
 * handler) map. [specs] is what the provider serializes into the request's
 * `tools[]`; [execute] dispatches a [ToolCall] to its handler.
 *
 * Unknown tools and handler exceptions are never thrown up the agent loop —
 * they become an error [ToolExecutionResult] so the model gets a chance to
 * correct course (architecture: the model plans, the registry only runs the
 * named functions).
 */
class ToolRegistry {
    private val specs = LinkedHashMap<String, ToolSpec>()
    private val handlers = LinkedHashMap<String, ToolHandler>()

    /** Register a callable. Re-registering the same name replaces it. */
    fun register(spec: ToolSpec, handler: ToolHandler): ToolRegistry {
        specs[spec.name] = spec
        handlers[spec.name] = handler
        return this
    }

    fun specs(): List<ToolSpec> = specs.values.toList()

    fun has(name: String): Boolean = name in handlers

    fun execute(name: String, argsJson: String): ToolExecutionResult =
        handlers[name]?.let { handler ->
            try {
                ToolExecutionResult(name, handler.invoke(argsJson))
            } catch (e: Throwable) {
                ToolExecutionResult(name, "tool error: ${e.message ?: e::class.java.simpleName}", "handler exception")
            }
        } ?: ToolExecutionResult(name, "unknown tool: $name", "unknown tool")

    companion object {
        /**
         * The four deterministic built-in tools used to prove the agent loop end
         * to end (and as useful defaults): echo, add, multiply, and a
         * deterministic now (the clock is injected, so tests are reproducible).
         *
         * @param epochSeconds a fixed "current time" for the `now` tool.
         */
        fun builtIns(epochSeconds: Long = 0L): ToolRegistry =
            ToolRegistry()
                .register(
                    ToolSpec("echo", "Return the given text unchanged.", """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}"""),
                    ToolHandler { args -> JSONObject(args).optString("text", "") },
                )
                .register(
                    ToolSpec("add", "Add two integers.", """{"type":"object","properties":{"a":{"type":"integer"},"b":{"type":"integer"}},"required":["a","b"]}"""),
                    ToolHandler { args -> (parseInt(args, "a") + parseInt(args, "b")).toString() },
                )
                .register(
                    ToolSpec("multiply", "Multiply two integers.", """{"type":"object","properties":{"a":{"type":"integer"},"b":{"type":"integer"}},"required":["a","b"]}"""),
                    ToolHandler { args -> (parseInt(args, "a") * parseInt(args, "b")).toString() },
                )
                .register(
                    ToolSpec("now", "Current Unix time in seconds (the host clock).", """{"type":"object","properties":{}}"""),
                    ToolHandler { epochSeconds.toString() },
                )

        private fun parseInt(argsJson: String, key: String): Int {
            val v = JSONObject(argsJson).opt(key)
            return (v as? Number)?.toInt() ?: JSONObject(argsJson).optString(key).trim().toInt()
        }
    }
}
