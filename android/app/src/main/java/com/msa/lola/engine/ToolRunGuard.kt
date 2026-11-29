package com.msa.lola.engine

/** Per-run admission: reject an entire invalid batch before any handler runs. */
internal class ToolRunGuard(private val maxCalls: Int = 16, private val maxArgumentChars: Int = 8192) {
    private val seen = HashSet<String>()
    init { require(maxCalls in 1..128 && maxArgumentChars in 1..65536) }

    fun admit(calls: List<Pair<String, String>>): String? {
        if (calls.size > maxCalls - seen.size) return "TOOL_BUDGET_EXCEEDED"
        val batch = HashSet<String>()
        for ((id, args) in calls) {
            if (id.isBlank() || id.length > 128 || args.length > maxArgumentChars) return "INVALID_TOOL_CALL"
            if (id in seen || !batch.add(id)) return "DUPLICATE_TOOL_CALL"
        }
        seen.addAll(batch)
        return null
    }
}
