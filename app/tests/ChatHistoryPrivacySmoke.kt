package com.lola.aigentic

/** Zero-Android-dependency regression for cloud history filtering. */
fun main() {
    val secret = "PRIVATE_SOURCE_8471"
    val cases = listOf(
        Triple("assistant_local", "device observation $secret", false),
        Triple("user_local", "private offline user prompt $secret", false),
        Triple("tool", "tool observation $secret", false),
        Triple("agent", "agent observation $secret", false),
        Triple("assistant", "(L0:local) $secret", false),
        Triple("assistant", "  (L0:local) $secret", false),
        Triple("assistant", "[L0 · no provider enabled] offline", false),
        Triple("assistant", "(L7:cloud) [Local-only observations — document contents NOT sent to the AI provider.] $secret", false),
        Triple("assistant", "ordinary remote response", true),
        Triple("user", "ordinary user prompt", true),
        Triple("system", "trusted system", false)
    )
    cases.forEachIndexed { index, (role, content, expected) ->
        val actual = ChatHistoryPrivacy.maySend(role, content)
        check(actual == expected) { "case ${index+1}: $role expected=$expected actual=$actual" }
        println("PASS ${index+1} / ${cases.size} : $role")
    }

    val legacyMarker = "[Local-only observations — document contents NOT sent to the AI provider.]"
    data class CloudCase(val role: String, val text: String, val consent: Boolean, val expected: String?)
    val migration = listOf(
        CloudCase("user", "legacy private user", false, null),
        CloudCase("assistant", "legacy private assistant", false, null),
        CloudCase("user", "legacy private user", true, "user"),
        CloudCase("assistant", "ordinary legacy assistant", true, "assistant"),
        CloudCase("assistant", legacyMarker + secret, true, null),
        CloudCase("user_cloud", "new online prompt", false, "user"),
        CloudCase("assistant_cloud", "new provider reply", false, "assistant"),
        CloudCase("user_local", "offline-only prompt" + secret, true, null),
        CloudCase("assistant_local", "local document" + secret, true, null),
        CloudCase("tool", "local plan", true, null)
    )
    val secretFilename = "CONFIDENTIAL_AIRCRAFT_MANUAL_993"
    var localContextReadCount = 0
    val contextSupplier = { localContextReadCount++; "Work files: $secretFilename" }
    val denied = ChatHistoryPrivacy.agentPlanningContext(contextSupplier, true, false)
    check(!denied.contains(secretFilename) && localContextReadCount == 0)
    println("PASS planning context withheld from unconsented provider")
    val approved = ChatHistoryPrivacy.agentPlanningContext(contextSupplier, true, true)
    check(approved.contains(secretFilename) && localContextReadCount == 1)
    println("PASS approved planning context visible for this request")
    check(ChatHistoryPrivacy.agentPlanningContext(contextSupplier, false, false).contains(secretFilename))
    println("PASS offline planning retains local context")
    check(!ChatHistoryPrivacy.maySummarizeRemotely(listOf("list_works"), false))
    println("PASS unconsented Work listing blocked from cloud summary")
    check(!ChatHistoryPrivacy.maySummarizeRemotely(listOf("status", "list_sessions"), false))
    println("PASS unconsented session inventory blocked from cloud summary")
    check(!ChatHistoryPrivacy.maySummarizeRemotely(listOf("status"), false))
    println("PASS local status/provider/session metadata withheld without consent")
    check(ChatHistoryPrivacy.maySummarizeRemotely(listOf("read_work_file"), true))
    println("PASS explicitly consented document summary permitted")

    migration.forEachIndexed { index, case ->
        val actual = ChatHistoryPrivacy.cloudRole(case.role, case.text, case.consent)
        check(actual == case.expected) {
            "migration case ${index + 1}: ${case.role}, consent=${case.consent}; expected=${case.expected}, actual=$actual"
        }
        println("PASS migration ${index + 1} / ${migration.size}: ${case.role}")
    }
}
