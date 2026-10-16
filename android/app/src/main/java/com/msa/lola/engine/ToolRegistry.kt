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

/** Tool handlers that participate in the parent agent's Stop signal. */
fun interface CancellableToolHandler {
    fun invoke(argsJson: String, cancellation: Cancellation): String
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
class ToolRegistry(
    private val maxArgumentChars: Int = 32_768,
    private val maxOutputChars: Int = 65_536,
) {
    init {
        require(maxArgumentChars > 0 && maxOutputChars > 0)
    }
    private val specs = LinkedHashMap<String, ToolSpec>()
    private val handlers = LinkedHashMap<String, CancellableToolHandler>()

    /** Register a callable. Re-registering the same name replaces it. */
    fun register(spec: ToolSpec, handler: ToolHandler): ToolRegistry {
        specs[spec.name] = spec
        handlers[spec.name] = CancellableToolHandler { args, _ -> handler.invoke(args) }
        return this
    }

    /** Prefer this overload for long-running model or file tools. */
    fun registerCancellable(spec: ToolSpec, handler: CancellableToolHandler): ToolRegistry {
        specs[spec.name] = spec
        handlers[spec.name] = handler
        return this
    }

    fun specs(): List<ToolSpec> = specs.values.toList()

    fun has(name: String): Boolean = name in handlers

    /** Backward-compatible non-cancellable API for existing deterministic tools. */
    fun execute(name: String, argsJson: String): ToolExecutionResult =
        execute(name, argsJson, Cancellation.NONE)

    /** Pass the active token for agent tools that can block. */
    fun execute(name: String, argsJson: String, cancellation: Cancellation): ToolExecutionResult {
        if (cancellation.cancelled) throw Cancelled("tool execution stopped")
        val handler = handlers[name] ?: return ToolExecutionResult(name, "unknown tool: $name", "unknown tool")
        if (argsJson.length > maxArgumentChars) {
            return ToolExecutionResult(name, "tool arguments exceed limit", "arguments too large")
        }
        try {
            JSONObject(argsJson)
        } catch (_: org.json.JSONException) {
            return ToolExecutionResult(name, "tool arguments must be a JSON object", "invalid arguments")
        }
        return try {
            val output = handler.invoke(argsJson, cancellation)
            if (cancellation.cancelled) throw Cancelled("tool execution stopped")
            if (output.length > maxOutputChars) {
                ToolExecutionResult(name, "tool output exceeds limit", "output too large")
            } else {
                ToolExecutionResult(name, output)
            }
        } catch (e: Cancelled) {
            throw e
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Never send provider/server exception text (which may contain secrets) to the model.
            ToolExecutionResult(name, "tool execution failed", "handler exception")
        }
    }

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
