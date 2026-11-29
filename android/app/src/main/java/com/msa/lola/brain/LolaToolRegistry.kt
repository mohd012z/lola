package com.msa.lola.brain

import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ToolHandler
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
 * When a [SkillStore] is provided (the "train deeper" slice), three more
 * tools make the on-device learning loop callable by the cloud planner:
 *  - `learn_episode` — record one observed episode (outcome + action +
 *    observations) into the store.
 *  - `compile_skill` — compile the stored episodes of a domain into an
 *    inspectable competence (conditions, diagnosis, recovery, steps) and
 *    persist it.
 *  - `run_skill` — run a stored skill against the current observations:
 *    applied / condition_not_met / unobserved — no inference, no network.
 *
 * Backward-compat: with `skills = null` the registry is EXACTLY the two-tool
 * pre-change set (the cloud request's tools[] is byte-identical).
 *
 * Handlers are plain `fun` (no coroutines) and bridge to the suspend engine
 * with [runBlocking] — the same pattern [EngineProviderAdapter] uses, so the
 * JVM tests can drive them without a network.
 */
class LolaToolRegistry(
    private val localEngine: LocalEngine,
    private val memory: ConversationMemory = ConversationMemory(),
    private val skills: SkillStore? = null,
) {
    fun build(cancellation: Cancellation = Cancellation.NONE): ToolRegistry = ToolRegistry().apply {
        register(
            ToolSpec(
                name = "local_answer",
                description = "Ask the on-device (offline GGUF) LOLA engine to answer or compute something. Returns its text answer.",
                parameters = """{"type":"object","properties":{"question":{"type":"string"}},"required":["question"]}""",
            ),
            ToolHandler { args ->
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
        skills?.let { store ->
            register(
                ToolSpec(
                    name = "learn_episode",
                    description = "Record one observed episode into on-device skill learning (domain, outcome SUCCESS|FAILED, action, observations map).",
                    parameters = """{"type":"object","properties":{"domain":{"type":"string"},"outcome":{"type":"string"},"action":{"type":"string"},"observations":{"type":"object"}},"required":["domain","outcome"]}""",
                ),
                ToolHandler { args ->
                    val o = JSONObject(args)
                    val domain = o.optString("domain", "").trim()
                    val outcome = o.optString("outcome", "").trim().uppercase()
                    when {
                        domain.isEmpty() -> "empty domain"
                        outcome !in setOf("SUCCESS", "FAILED", "FALSIFIED") -> "outcome must be SUCCESS, FAILED or FALSIFIED"
                        else -> {
                            val obs = o.optJSONObject("observations")
                            val observations = if (obs == null) emptyMap() else obs.keys().asSequence().associateWith { obs.getString(it) }
                            store.remember(
                                listOf(
                                    SkillEpisode(
                                        episodeId = "${domain}-${System.currentTimeMillis()}-${store.episodes().size}",
                                        outcome = outcome,
                                        action = o.optString("action", ""),
                                        observations = observations,
                                    )
                                )
                            )
                            "recorded ${outcome} episode for $domain (${store.episodes().size} stored)"
                        }
                    }
                },
            )
            register(
                ToolSpec(
                    name = "compile_skill",
                    description = "Compile the stored episodes of a domain into an on-device skill (conditions, diagnosis, recovery). Deterministic, no inference.",
                    parameters = """{"type":"object","properties":{"domain":{"type":"string"}},"required":["domain"]}""",
                ),
                ToolHandler { args ->
                    val domain = JSONObject(args).optString("domain", "").trim()
                    if (domain.isEmpty()) "empty domain"
                    else {
                        val skill = DeviceSkillCompiler.compile(store.episodes(), domain)
                        store.saveSkill(skill)
                        val out = JSONObject()
                        out.put("status", skill.status)
                        out.put("diagnosis", skill.diagnosis)
                        out.put("recovery_action", skill.recoveryAction)
                        out.put("conditions", conditionsJson(skill.conditions))
                        out.toString()
                    }
                },
            )
            register(
                ToolSpec(
                    name = "run_skill",
                    description = "Run a stored on-device skill against current observations. Returns applied / condition_not_met / unobserved / incomplete. No inference, no network.",
                    parameters = """{"type":"object","properties":{"domain":{"type":"string"},"observations":{"type":"object"}},"required":["domain","observations"]}""",
                ),
                ToolHandler { args ->
                    val o = JSONObject(args)
                    val domain = o.optString("domain", "").trim()
                    if (domain.isEmpty()) "empty domain"
                    else {
                        val skill = store.skill(domain)
                        if (skill == null) "no stored skill for $domain"
                        else {
                            val obs = o.optJSONObject("observations")
                            val observations = if (obs == null) emptyMap() else obs.keys().asSequence().associateWith { obs.getString(it) }
                            val res = DeviceSkillCompiler.run(skill, domain, observations)
                            val out = JSONObject()
                            out.put("reason", res.reason)
                            out.put("success", res.success)
                            res.diagnosis?.let { out.put("diagnosis", it) }
                            res.action?.let { out.put("action", it) }
                            out.toString()
                        }
                    }
                },
            )
        }
    }

    private fun conditionsJson(conditions: List<Pair<String, String>>): JSONObject {
        val o = JSONObject()
        conditions.forEach { (k, v) -> o.put(k, v) }
        return o
    }
}
