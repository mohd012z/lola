package com.msa.lola.brain

/**
 * On-device skill learning — the Android mirror of the P10 knowledge compiler
 * (lola_knowledge_compiler.py), which compiles COMPETENCE, not text:
 * episodes -> common structure -> exceptions -> candidate skill -> run ->
 * transfer -> regression.
 *
 * "Study and train deeper" (2026-10-15, the ChatGPT-Brain infographic): its
 * "LEARNING (Limited)" panel is ChatGPT's honest limit — "I don't learn
 * permanently from every chat". lola's answer to that limit is this: a
 * deterministic, inspectable skill that is COMPILED on-device from episodic
 * experience and REUSED with no cloud, no GGUF inference, no network — the
 * P11 "learn once -> seal -> reuse" proof, mirrored to the app layer.
 *
 * P10 parity (documented divergences only):
 *  - observation values are String (the on-device tool surface is JSON strings)
 *    where P10 uses Any;
 *  - P10's independent-origin dedup (lola_experience_compiler) is a
 *    preprocessing layer; here episodes arrive already curated (the tool's
 *    contract), and the fail-closed rules (fewer than 2 successes,
 *    non-unanimous recovery action) are preserved exactly;
 *  - P10's `transfer_skill` (name-mapped run) is out of scope for the on-device
 *    slice — same shape, next iteration.
 *
 * Pure JVM: no Android imports, no network, no model calls. `org.json` only in
 * the persistence layer (same dependency the tool registry already uses).
 */

/** One observed episode of experience: what was seen, what happened, what worked. */
data class SkillEpisode(
    val episodeId: String,
    /** "SUCCESS" | "FAILED" | "FALSIFIED" (P10's classification set). Anything else is ignored. */
    val outcome: String,
    /** The action that was taken (must be unanimous across successes to compile). */
    val action: String,
    val observations: Map<String, String>,
)

/** A check/diagnose/recover step in the compiled procedure (P10 SkillStep). */
data class DeviceSkillStep(
    val kind: String,          // "check" | "diagnose" | "recover"
    val key: String? = null,
    val expected: String? = null,
    val value: String? = null,
)

/**
 * The compiled competence (P10 CandidateSkill mirror). `conditions` are the
 * discriminating key=value tests: the success-constant observations that
 * deviate in a failure. `status` is "COMPILED" or "INCOMPLETE" (fail-closed:
 * not enough independent success, or no unanimous recovery action).
 */
data class DeviceSkill(
    val domain: String,
    val status: String,
    val episodeIds: List<String>,
    val successEpisodeIds: List<String>,
    val conditions: List<Pair<String, String>>,
    val diagnosis: String,
    val recoveryAction: String,
    val steps: List<DeviceSkillStep>,
) {
    val compiled: Boolean get() = status == "COMPILED"
}

/** A run result — P10 SkillRunResult mirror. [reason]: applied | condition_not_met | unobserved | incomplete | domain_mismatch. */
data class DeviceSkillRunResult(
    val success: Boolean,
    val diagnosis: String?,
    val action: String?,
    val reason: String,
    val checks: List<CheckResult> = emptyList(),
) {
    data class CheckResult(val key: String, val expected: String, val seen: String?, val ok: Boolean)
}

object DeviceSkillCompiler {
    private val SUCCESS = setOf("SUCCESS")
    private val FAILURE = setOf("FAILED", "FALSIFIED")

    /** episodes -> common structure -> discriminating conditions -> skill. Deterministic. */
    fun compile(episodes: List<SkillEpisode>, domain: String): DeviceSkill {
        require(domain.isNotBlank()) { "domain must not be blank" }
        val successes = episodes.filter { it.outcome in SUCCESS }
        val failures = episodes.filter { it.outcome in FAILURE }
        val ids = episodes.map { it.episodeId }.sorted()
        val successIds = successes.map { it.episodeId }.sorted()

        if (successes.size < 2) {
            // Not enough independent success to compile — fail closed (P10).
            return DeviceSkill(domain, "INCOMPLETE", ids, successIds, emptyList(), "", "", emptyList())
        }

        // Common structure: keys present in ALL successes with a constant value.
        val allKeys = successes.flatMap { it.observations.keys }.toSortedSet()
        val common = mutableMapOf<String, String>()
        for (key in allKeys) {
            val presentInAll = successes.all { key in it.observations }
            val values = successes.mapNotNull { it.observations[key] }.toSet()
            if (presentInAll && values.size == 1) common[key] = values.first()
        }

        // Discriminating tests: success-constant keys that deviate in a failure.
        // (Map.Entry has no operator Invoke, so a destructuring `(k, v) ->`
        // lambda is NOT valid on entries — K2: "Unresolved reference 'key'".)
        val conditions = common.entries
            .filter { e -> failures.any { f -> f.observations.containsKey(e.key) && f.observations[e.key] != e.value } }
            .sortedBy { it.key }
            .map { it.key to it.value }

        // Failure recovery: the action that worked in successes — must be unanimous.
        val actions = successes.map { it.action }.toSet()
        if (actions.size != 1 || actions.first().isEmpty()) {
            return DeviceSkill(domain, "INCOMPLETE", ids, successIds, emptyList(), "", "", emptyList())
        }
        val recovery = actions.first()

        val diagnosis =
            if (conditions.isNotEmpty()) "$domain: " + conditions.joinToString("; ") { "${it.first}=${it.second}" }
            else "$domain: pattern confirmed"

        val steps = buildList {
            conditions.forEach { (key, expected) -> add(DeviceSkillStep("check", key, expected, null)) }
            add(DeviceSkillStep("diagnose", null, null, diagnosis))
            add(DeviceSkillStep("recover", null, null, recovery))
        }

        return DeviceSkill(domain, "COMPILED", ids, successIds, conditions, diagnosis, recovery, steps)
    }

    /** Run a skill against live observations (P10 _evaluate + run_skill). */
    fun run(skill: DeviceSkill, domain: String, observations: Map<String, String>): DeviceSkillRunResult {
        if (domain != skill.domain) {
            return DeviceSkillRunResult(false, null, null, "domain_mismatch")
        }
        if (!skill.compiled) {
            return DeviceSkillRunResult(false, null, null, "incomplete")
        }
        val checks = mutableListOf<DeviceSkillRunResult.CheckResult>()
        for ((key, expected) in skill.conditions) {
            val seen = observations[key]
            checks.add(DeviceSkillRunResult.CheckResult(key, expected, seen, seen == expected))
            if (seen == null) {
                return DeviceSkillRunResult(false, null, null, "unobserved", checks)
            }
        }
        if (checks.any { !it.ok }) {
            return DeviceSkillRunResult(false, null, null, "condition_not_met", checks)
        }
        return DeviceSkillRunResult(true, skill.diagnosis, skill.recoveryAction, "applied", checks)
    }
}
