package com.msa.lola.chat

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal val Context.agentsDataStore by preferencesDataStore(name = "agents")

internal val AGENTS_LIST_KEY = stringPreferencesKey("agents.list")

/**
 * The selectable professional capability types for a custom agent (Anam:
 * "can select the capability professional type"). Ten types, each with a
 * deterministic persona — the persona is pure text prepended to the prompt,
 * so choosing a capability never changes routing, privacy, or the engine.
 */
enum class AgentCapability(val id: String, val label: String, val persona: String) {
    SOFTWARE_ENGINEER(
        "software_engineer", "Software Engineer",
        "Answer as a professional software engineer: be precise, code-first, and explain trade-offs and failure modes.",
    ),
    DATA_ANALYST(
        "data_analyst", "Data Analyst",
        "Answer as a professional data analyst: quantify, cite what you would measure, separate signal from noise, and state assumptions.",
    ),
    RESEARCH_ANALYST(
        "research_analyst", "Research Analyst",
        "Answer as a professional research analyst: compare sources, weigh evidence, and mark what is verified vs inferred.",
    ),
    WRITER(
        "writer", "Writer / Editor",
        "Answer as a professional writer and editor: clear structure, strong opening, concise prose, no filler.",
    ),
    TRANSLATOR(
        "translator", "Translator",
        "Answer as a professional translator: preserve meaning, tone, and terminology; note any ambiguity you must choose over.",
    ),
    TEACHER(
        "teacher", "Teacher / Mentor",
        "Answer as a professional teacher: start from first principles, build step by step, and check understanding with an example.",
    ),
    PRODUCT_MANAGER(
        "product_manager", "Product Manager",
        "Answer as a professional product manager: user value first, scope trade-offs explicitly, propose the smallest shippable step.",
    ),
    CUSTOMER_SUPPORT(
        "customer_support", "Customer Support Specialist",
        "Answer as a professional support specialist: empathetic, calm, step-by-step, and end with a concrete next action.",
    ),
    CREATIVE_DESIGNER(
        "creative_designer", "Creative Designer",
        "Answer as a professional creative designer: concept-first, name the constraints, and give options with the rationale for each.",
    ),
    GENERALIST(
        "generalist", "Generalist",
        "Answer as a capable generalist: direct, practical, and honest about what you do and do not know.",
    ),
}

/** A user-created agent: a name + one professional capability (the work it identifies). */
data class AgentProfile(
    val id: String,
    val name: String,
    val capability: AgentCapability,
    val createdAt: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("capability", capability.id)
        put("created", createdAt)
    }

    companion object {
        fun fromJson(o: JSONObject): AgentProfile? {
            val cap = AgentCapability.entries.firstOrNull { it.id == o.optString("capability") } ?: return null
            val name = o.optString("name").trim()
            if (name.isEmpty()) return null
            return AgentProfile(o.optString("id"), name, cap, o.optLong("created"))
        }
    }
}

/** The hard cap (Anam: "can create 10 agents"). */
const val MAX_AGENTS = 10

sealed interface AgentResult {
    data class Success(val profile: AgentProfile) : AgentResult
    data class NameTaken(val name: String) : AgentResult
    data class AtCapacity(val max: Int) : AgentResult
    data class InvalidName(val name: String) : AgentResult
}

/**
 * DataStore-backed agent roster (survives relaunch). ONE JSON array pref
 * (`agents.list`) — atomic whole-array writes, cap of [MAX_AGENTS], unique
 * names (case-insensitive). LOCAL_ONLY: names + capability ids, nothing
 * else; no token, no prompt content.
 *
 * open: the JVM test substitutes an in-memory double.
 */
open class AgentProfileStore(private val context: Context) {

    open suspend fun list(): List<AgentProfile> = try {
        val raw: String? = context.agentsDataStore.data.first()[AGENTS_LIST_KEY]
        if (raw.isNullOrBlank()) emptyList() else parse(raw)
    } catch (_: Exception) {
        emptyList()
    }

    open suspend fun get(id: String): AgentProfile? = list().firstOrNull { it.id == id }

    open suspend fun add(name: String, capability: AgentCapability): AgentResult {
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > 40) return AgentResult.InvalidName(name)
        val current = list()
        if (current.size >= MAX_AGENTS) return AgentResult.AtCapacity(MAX_AGENTS)
        if (current.any { it.name.equals(clean, ignoreCase = true) }) return AgentResult.NameTaken(clean)
        val profile = AgentProfile(UUID.randomUUID().toString().take(8), clean, capability, System.currentTimeMillis())
        save(current + profile)
        return AgentResult.Success(profile)
    }

    open suspend fun remove(id: String): Boolean {
        val current = list()
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return false
        save(next)
        return true
    }

    open suspend fun save(profiles: List<AgentProfile>) {
        context.agentsDataStore.edit { p ->
            p[AGENTS_LIST_KEY] = JSONArray().apply { profiles.forEach { put(it.toJson()) } }.toString()
        }
    }

    private fun parse(raw: String): List<AgentProfile> = try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { AgentProfile.fromJson(arr.getJSONObject(it)) }
    } catch (_: Exception) {
        emptyList()
    }
}

/**
 * The persona wrapper — pure, deterministic, zero model calls. [agent] == null
 * returns [base] BYTE-IDENTICAL (no agent = exactly the pre-multi-agent
 * behaviour). Otherwise the professional persona is prepended, so the same
 * prompt under "Nova (Software Engineer)" reads as an engineer.
 */
fun agentPersonaPrompt(agent: AgentProfile?, base: String): String {
    if (agent == null) return base
    return "You are \"${agent.name}\", a ${agent.capability.label} professional.\n" +
        "${agent.capability.persona}\n" +
        "Respond in that professional role; be specific and honest about limits.\n\n" +
        base
}
