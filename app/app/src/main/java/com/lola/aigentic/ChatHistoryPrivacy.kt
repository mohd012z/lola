package com.lola.aigentic

/**
 * Fail-closed cloud-history filter.
 *
 * Locally generated file observations use role assistant_local and are never
 * included in a provider wire request. Older sessions may have saved those
 * observations under the assistant role, so known legacy no-consent/local
 * markers are also excluded. User messages and ordinary remote assistant
 * messages retain the current history behavior.
 *
 * Independent from Android APIs so this policy can be tested with kotlinc.
 */
internal object ChatHistoryPrivacy {
    /**
     * Convert persisted, provenanced chat roles into provider wire roles.
     * Untagged pre-migration history is always denied unless THIS request
     * explicitly allows the eligible legacy messages.
     *
     * No session-wide approval is stored: consent expires at call return.
     */
    fun cloudRole(role: String, content: String, allowLegacy: Boolean): String? =
        when (role) {
            "user_cloud" -> "user"
            "assistant_cloud" -> "assistant"
            "user", "assistant" -> if (allowLegacy && maySend(role, content)) role else null
            else -> null
        }

    /**
     * Work name, SAF folder paths and filenames are local document metadata.
     * The cloud planner must not receive them before per-request approval.
     * Lazily evaluate localContext so denied requests do not even read it.
     */
    fun agentPlanningContext(
        localContext: () -> String,
        externalProvider: Boolean,
        allowFileContentEgress: Boolean
    ): String =
        if (externalProvider && !allowFileContentEgress)
            "Local Work metadata withheld until explicit file-sharing approval."
        else localContext()

    /** Local tool results may reveal Work names, document filenames and
     * session details. Only a pure status query is cloud-safe by default.
     * Any other observation requires this request's explicit approval. */
    fun maySummarizeRemotely(toolNames: List<String>, approved: Boolean): Boolean =
        approved || toolNames.all { it == "status" }

    fun maySend(role: String, content: String): Boolean {
        if (role == "user") return true
        if (role != "assistant") return false
        val body = content.trimStart()
        return !body.startsWith("(L0:local)") &&
            !body.startsWith("[L0 · no provider enabled]") &&
            !body.contains("[Local-only observations")
    }
}
