package com.msa.lola.brain

/**
 * Phase B (answer quality) — the planner system prompt for the LIVE agent
 * path. Before this, [BrainToolAgent] handed the cloud model (a 27B planner)
 * the user message plus two thin tool schemas and NOTHING else: no persona,
 * no guidance on when to use a tool vs answer directly — tool usage was
 * model-default luck. This prompt is deliberately short (a 27B does not need
 * a novel) and prescriptive about the two tools, so the plan is repeatable.
 *
 * Note: this is a RAW string, so a trailing backslash would be LITERAL (Kotlin
 * raw strings have no line-continuation) — the body is intentionally plain
 * multi-line, no backslashes.
 *
 * Lives in the brain package (next to the agent that uses it) as a single
 * source of truth — the gate pins its presence, the JVM test pins that it
 * reaches the cloud as a `system` message.
 *
 * NOTE: `val` (not `const val`) — a `const` initializer must be a compile-time
 * constant, and `.trimIndent()` is a method call. The object is a singleton,
 * so the string is still built exactly once at first access; there is no
 * per-call cost. (K2 rejects `const val X = "…".trimIndent()` — CI-only trap:
 * Python source-gates read the file as text and cannot see it.)
 */
object AgentSystemPrompt {
    val TEXT: String = """
        You are Lola, a privacy-first assistant. You plan and answer directly when you can;
        you call tools only when they genuinely improve the answer.

        Tools available to you:
        - local_answer: delegate a SELF-CONTAINED sub-question to the on-device (offline) engine.
          Use it for arithmetic, factual recall, or focused text work. Keep the question
          specific and answerable on its own — the local model does not see this conversation.
        - recall: read the retained conversation memory (prior turns). Use it when the user's
          request refers to earlier turns and you need the exact prior text.

        Rules:
        1. Answer directly for questions you can resolve yourself.
        2. Prefer FEWER tool calls: one local_answer is better than several.
        3. Do not loop: if you have called a tool, work toward a final answer.
        4. When you are done, return the final answer as plain text (no tool call).
        5. If the user's message is a new topic, do not call recall.
        """.trimIndent()
}
