package com.msa.lola.engine

/**
 * A coarse progress event emitted while a tool-agent run is in flight, so a UI
 * can show live activity (round N, calling tool X, tool X result) instead of a
 * dead spinner for the whole multi-round loop.
 *
 * `phase` is a stable string (the codebase's string-evidence convention, cf.
 * `GenerateResult.evidenceState` / `ToolAgentResult.status`):
 *  - `ROUND`        — about to send round [round] to the cloud.
 *  - `TOOL_CALL`    — the model asked for tool [tool] ([detail] = truncated args).
 *  - `TOOL_RESULT`  — [tool] returned ([detail] = ok+length or the error).
 *  - `SERVE_LOCAL`  — (brain layer) cloud not ready, answering on-device.
 *  - `AGENT_DONE`   — (brain layer) terminal event ([detail] = final status).
 *
 * Deliberately minimal and allocation-light: one small data class per event, no
 * Android, no coroutines. The callback is invoked on whatever thread the run is
 * executing on — a UI must hop to its main thread to apply the state.
 */
data class AgentEvent(
    val phase: String,
    val round: Int = 0,
    val tool: String? = null,
    val detail: String? = null,
)
