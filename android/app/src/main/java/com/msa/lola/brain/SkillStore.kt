package com.msa.lola.brain

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * On-device persistence for compiled skills + raw episodes (P11 "learn once,
 * reuse offline" made durable): the competence lives in the app's files dir,
 * so a sealed-learning run — no cloud, no GGUF, no network — still answers
 * from what it learned.
 *
 * Privacy: same discipline as the rest of the brain — plain JSON in the
 * app-private files dir (never a shared external dir), no credentials, no
 * provider ids. The injected [File] makes it pure-JVM testable.
 *
 * Deterministic serialization: episodes/skills are ordered by (domain,
 * episodeId); JSON keys are written in a fixed order, so the on-disk bytes are
 * reproducible for a given store state.
 */
class SkillStore(private val root: File) {

    private val episodesFile get() = File(root, "episodes.json")
    private val skillsFile get() = File(root, "skills.json")

    /** Append an episode (replaces any existing episode with the same id). */
    fun remember(episodes: List<SkillEpisode>) {
        require(episodes.isNotEmpty()) { "no episodes to remember" }
        // (loadEpisodes() + episodes) is a List — no toMutableMap() on a List.
        val all = linkedMapOf<String, SkillEpisode>()
        (loadEpisodes() + episodes).forEach { all[it.episodeId] = it }
        val ordered = all.values.sortedWith(compareBy({ it.episodeId }))
        root.mkdirs()
        episodesFile.writeText(episodesJson(ordered).toString(2))
    }

    fun episodes(): List<SkillEpisode> = loadEpisodes()

    fun clearEpisodes() {
        if (episodesFile.exists()) episodesFile.delete()
    }

    /** Save a compiled skill (keyed by domain; re-compile replaces). */
    fun saveSkill(skill: DeviceSkill) {
        require(skill.domain.isNotBlank()) { "skill domain must not be blank" }
        // loadSkills() is a LIST — no toMutableMap() on a List; key by domain.
        val skills = loadSkills().associateBy { it.domain }.toMutableMap()
        skills[skill.domain] = skill
        root.mkdirs()
        skillsFile.writeText(skillsJson(skills.values.sortedBy { it.domain }).toString(2))
    }

    fun skills(): List<DeviceSkill> = loadSkills()

    fun skill(domain: String): DeviceSkill? = loadSkills().firstOrNull { it.domain == domain }

    fun clearSkills() {
        if (skillsFile.exists()) skillsFile.delete()
    }

    fun clearAll() {
        clearEpisodes()
        clearSkills()
    }

    // --- deterministic (de)serialization -----------------------------------

    private fun loadEpisodes(): List<SkillEpisode> {
        if (!episodesFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(episodesFile.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                SkillEpisode(
                    episodeId = o.getString("episode_id"),
                    outcome = o.getString("outcome"),
                    action = o.optString("action", ""),
                    observations = mapJson(o.optJSONObject("observations")),
                )
            }.sortedWith(compareBy({ it.episodeId }))
        } catch (e: Exception) {
            // Corrupt store is a controlled empty, not a crash (fail-closed).
            emptyList()
        }
    }

    private fun loadSkills(): List<DeviceSkill> {
        if (!skillsFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(skillsFile.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val conds = o.getJSONArray("conditions")
                val checks = mutableListOf<DeviceSkillStep>()
                val steps = o.getJSONArray("steps")
                for (j in 0 until steps.length()) {
                    val s = steps.getJSONObject(j)
                    checks.add(
                        DeviceSkillStep(
                            kind = s.getString("kind"),
                            key = if (s.isNull("key")) null else s.optString("key"),
                            expected = if (s.isNull("expected")) null else s.optString("expected"),
                            value = if (s.isNull("value")) null else s.optString("value"),
                        )
                    )
                }
                DeviceSkill(
                    domain = o.getString("domain"),
                    status = o.getString("status"),
                    episodeIds = stringList(o.getJSONArray("episode_ids")),
                    successEpisodeIds = stringList(o.getJSONArray("success_episode_ids")),
                    conditions = (0 until conds.length()).map { k ->
                        conds.getJSONArray(k).getString(0) to conds.getJSONArray(k).getString(1)
                    },
                    diagnosis = o.optString("diagnosis", ""),
                    recoveryAction = o.optString("recovery_action", ""),
                    steps = checks,
                )
            }.sortedBy { it.domain }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun mapJson(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        return o.keys().asSequence().sorted().associateWith { o.getString(it) }
    }

    private fun stringList(arr: JSONArray): List<String> = (0 until arr.length()).map { arr.getString(it) }

    private fun episodesJson(list: List<SkillEpisode>): JSONArray {
        val arr = JSONArray()
        list.forEach { e ->
            val o = JSONObject()
            o.put("episode_id", e.episodeId)
            o.put("outcome", e.outcome)
            o.put("action", e.action)
            val obs = JSONObject()
            e.observations.toSortedMap().forEach { (k, v) -> obs.put(k, v) }
            o.put("observations", obs)
            arr.put(o)
        }
        return arr
    }

    private fun skillsJson(list: List<DeviceSkill>): JSONArray {
        val arr = JSONArray()
        list.forEach { s ->
            val o = JSONObject()
            o.put("domain", s.domain)
            o.put("status", s.status)
            o.put("episode_ids", JSONArray(s.episodeIds))
            o.put("success_episode_ids", JSONArray(s.successEpisodeIds))
            val conds2 = JSONArray()
            s.conditions.forEach { (k, v) ->
                val pair = JSONArray(); pair.put(k); pair.put(v); conds2.put(pair)
            }
            o.put("conditions", conds2)
            o.put("diagnosis", s.diagnosis)
            o.put("recovery_action", s.recoveryAction)
            val steps = JSONArray()
            s.steps.forEach { st ->
                val so = JSONObject()
                so.put("kind", st.kind)
                so.put("key", st.key ?: JSONObject.NULL)
                so.put("expected", st.expected ?: JSONObject.NULL)
                so.put("value", st.value ?: JSONObject.NULL)
                steps.put(so)
            }
            o.put("steps", steps)
            arr.put(o)
        }
        return arr
    }
}
