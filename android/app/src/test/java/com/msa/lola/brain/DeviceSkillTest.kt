package com.msa.lola.brain

import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * On-device skill learning (P10 knowledge-compiler mirror): the competence is
 * COMPILED from episodes and REUSED with no inference, no cloud, no network.
 * Plus the tool surface (learn_episode / compile_skill / run_skill) and the
 * backward-compat invariant (no store => exactly the two pre-change tools).
 *
 * Pure JVM (temp-dir stores), no Android.
 */
class DeviceSkillTest {

    private class FakeLocal(
        ready: Boolean = true,
        private val canned: String = "local answer",
    ) : LocalEngine {
        override val id = "fake-local"
        override val isLocal = true
        var up = ready
        var questions: List<String> = emptyList()
        override suspend fun health() = ProviderHealth(up, "fake local")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() { up = false }
        override suspend fun generate(r: GenerateRequest, cancellation: Cancellation): GenerateResult {
            questions = listOf(r.prompt)
            return GenerateResult(canned, id, local = true)
        }
    }

    // --- P10 compile parity --------------------------------------------------

    @Test fun `compiles conditions diagnosis and recovery from episodes`() {
        val episodes = listOf(
            SkillEpisode("e1", "SUCCESS", "restart pump", mapOf("voltage" to "nominal", "current" to "high", "mode" to "auto")),
            SkillEpisode("e2", "SUCCESS", "restart pump", mapOf("voltage" to "nominal", "current" to "high", "mode" to "auto")),
            SkillEpisode("e3", "FAILED", "ignore", mapOf("voltage" to "low", "current" to "high", "mode" to "auto")),
        )
        val skill = DeviceSkillCompiler.compile(episodes, "hvac")
        assertTrue(skill.compiled)
        // voltage is the discriminator (constant in successes, deviates in the failure);
        // current + mode are constant in BOTH -> context, not conditions.
        assertEquals(listOf("voltage" to "nominal"), skill.conditions)
        assertEquals("restart pump", skill.recoveryAction)
        assertEquals("hvac: voltage=nominal", skill.diagnosis)
        // steps: check -> diagnose -> recover
        assertEquals(listOf("check", "diagnose", "recover"), skill.steps.map { it.kind })
    }

    @Test fun `runs compiled skill applied condition-not-met and unobserved`() {
        val skill = DeviceSkillCompiler.compile(
            listOf(
                SkillEpisode("e1", "SUCCESS", "reboot", mapOf("net" to "down", "disk" to "ok")),
                SkillEpisode("e2", "SUCCESS", "reboot", mapOf("net" to "down", "disk" to "ok")),
                SkillEpisode("e3", "FAILED", "wait", mapOf("net" to "up", "disk" to "ok")),
            ),
            "infra",
        )
        assertTrue(DeviceSkillCompiler.run(skill, "infra", mapOf("net" to "down", "disk" to "ok")).success)
        val missed = DeviceSkillCompiler.run(skill, "infra", mapOf("net" to "up", "disk" to "ok"))
        assertFalse(missed.success)
        assertEquals("condition_not_met", missed.reason)
        val partial = DeviceSkillCompiler.run(skill, "infra", mapOf("disk" to "ok"))
        assertFalse(partial.success)
        assertEquals("unobserved", partial.reason)
        assertEquals("domain_mismatch", DeviceSkillCompiler.run(skill, "other", mapOf("net" to "down")).reason)
    }

    @Test fun `fails closed with fewer than two successes`() {
        val skill = DeviceSkillCompiler.compile(
            listOf(SkillEpisode("e1", "SUCCESS", "act", mapOf("a" to "1"))),
            "d",
        )
        assertFalse(skill.compiled)
        assertEquals("INCOMPLETE", skill.status)
        assertEquals("incomplete", DeviceSkillCompiler.run(skill, "d", mapOf("a" to "1")).reason)
    }

    @Test fun `fails closed when recovery action is not unanimous`() {
        val skill = DeviceSkillCompiler.compile(
            listOf(
                SkillEpisode("e1", "SUCCESS", "act-a", mapOf("a" to "1")),
                SkillEpisode("e2", "SUCCESS", "act-b", mapOf("a" to "1")),
                SkillEpisode("e3", "FAILED", "x", mapOf("a" to "2")),
            ),
            "d",
        )
        assertFalse(skill.compiled)
        assertEquals("", skill.recoveryAction)
    }

    @Test fun `unclassified outcomes are ignored`() {
        val skill = DeviceSkillCompiler.compile(
            listOf(
                SkillEpisode("e1", "SUCCESS", "act", mapOf("a" to "1")),
                SkillEpisode("e2", "SUCCESS", "act", mapOf("a" to "1")),
                SkillEpisode("e3", "PENDING", "act", mapOf("a" to "9")),
            ),
            "d",
        )
        // PENDING is neither success nor failure: no discriminator, but a
        // unanimous recovery still compiles a conditionless skill.
        assertTrue(skill.compiled)
        assertTrue(skill.conditions.isEmpty())
    }

    // --- store: persistence + determinism ------------------------------------

    @Test fun `store round-trips episodes and skills deterministically`() {
        val dir = Files.createTempDirectory("lola-skills").toFile()
        try {
            val store = SkillStore(dir)
            val episodes = listOf(
                SkillEpisode("b", "SUCCESS", "act", mapOf("y" to "2", "x" to "1")),
                SkillEpisode("a", "FAILED", "x", mapOf("x" to "9")),
            )
            store.remember(episodes)
            // loaded sorted by id
            assertEquals(listOf("a", "b"), store.episodes().map { it.episodeId })
            assertEquals(mapOf("x" to "1", "y" to "2"), store.episodes().first { it.episodeId == "b" }.observations)

            val skill = DeviceSkillCompiler.compile(
                listOf(
                    SkillEpisode("a1", "SUCCESS", "act", mapOf("x" to "1")),
                    SkillEpisode("a2", "SUCCESS", "act", mapOf("x" to "1")),
                    SkillEpisode("a3", "FAILED", "x", mapOf("x" to "9")),
                ),
                "d",
            )
            store.saveSkill(skill)
            val reloaded = store.skill("d")!!
            assertEquals("COMPILED", reloaded.status)
            assertEquals(listOf("x" to "1"), reloaded.conditions)
            assertEquals(skill.recoveryAction, reloaded.recoveryAction)
            assertEquals(skill.steps.map { it.kind }, reloaded.steps.map { it.kind })
            // a re-compile replaces the domain's skill
            val again = DeviceSkillCompiler.compile(
                listOf(
                    SkillEpisode("a1", "SUCCESS", "act-2", mapOf("x" to "1")),
                    SkillEpisode("a2", "SUCCESS", "act-2", mapOf("x" to "1")),
                ),
                "d",
            )
            store.saveSkill(again)
            assertEquals("act-2", store.skill("d")!!.recoveryAction)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `store is controlled-empty on a corrupt file and on clear`() {
        val dir = Files.createTempDirectory("lola-skills-corrupt").toFile()
        try {
            val store = SkillStore(dir)
            assertTrue(store.episodes().isEmpty())
            File(dir, "episodes.json").writeText("not json")
            assertTrue(store.episodes().isEmpty()) // corrupt -> empty, no crash
            store.remember(listOf(SkillEpisode("a", "SUCCESS", "act", mapOf("x" to "1"))))
            assertEquals(1, store.episodes().size)
            store.clearAll()
            assertTrue(store.episodes().isEmpty())
            assertTrue(store.skills().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    // --- tool surface ---------------------------------------------------------

    @Test fun `no store keeps exactly the two pre-change tools`() {
        val reg = LolaToolRegistry(FakeLocal(), ConversationMemory()).build()
        val names = reg.specs().map { it.name }.toSet()
        assertEquals(setOf("local_answer", "recall"), names)
    }

    @Test fun `store exposes the three learning tools`() {
        val dir = Files.createTempDirectory("lola-skills-tools").toFile()
        try {
            val reg = LolaToolRegistry(FakeLocal(), ConversationMemory(), SkillStore(dir)).build()
            val names = reg.specs().map { it.name }.toSet()
            assertEquals(setOf("local_answer", "recall", "learn_episode", "compile_skill", "run_skill"), names)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `learn compile and run through the tools with no inference`() {
        val dir = Files.createTempDirectory("lola-skills-e2e").toFile()
        try {
            val store = SkillStore(dir)
            val local = FakeLocal()
            val reg = LolaToolRegistry(local, ConversationMemory(), store).build()

            val r1 = reg.execute("learn_episode", """{"domain":"kv","outcome":"SUCCESS","action":"flush","observations":{"net":"up","load":"high"}}""")
            assertTrue(r1.ok)
            assertTrue(r1.output.startsWith("recorded SUCCESS episode for kv"))
            reg.execute("learn_episode", """{"domain":"kv","outcome":"SUCCESS","action":"flush","observations":{"net":"up","load":"high"}}""")
            reg.execute("learn_episode", """{"domain":"kv","outcome":"FAILED","action":"wait","observations":{"net":"down","load":"high"}}""")

            val compiled = reg.execute("compile_skill", """{"domain":"kv"}""")
            assertTrue(compiled.ok)
            assertTrue(compiled.output.contains("\"status\":\"COMPILED\""))
            assertTrue(compiled.output.contains("\"net\":\"up\"")) // the discriminator

            val hit = reg.execute("run_skill", """{"domain":"kv","observations":{"net":"up","load":"high"}}""")
            assertTrue(hit.output.contains("\"reason\":\"applied\""))
            assertTrue(hit.output.contains("\"action\":\"flush\""))
            val miss = reg.execute("run_skill", """{"domain":"kv","observations":{"net":"down","load":"high"}}""")
            assertTrue(miss.output.contains("\"reason\":\"condition_not_met\""))
            // the local inference engine was never consulted: the compiled
            // skill ran deterministically (no inference at reuse — the P11 seal).
            assertEquals(emptyList<String>(), local.questions)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `learning tools validate and fail closed`() {
        val dir = Files.createTempDirectory("lola-skills-validate").toFile()
        try {
            val reg = LolaToolRegistry(FakeLocal(), ConversationMemory(), SkillStore(dir)).build()
            assertTrue(reg.execute("learn_episode", """{"domain":"kv","outcome":"MAYBE"}""").output.contains("outcome must be"))
            assertTrue(reg.execute("learn_episode", """{"outcome":"SUCCESS"}""").output.contains("empty domain"))
            assertTrue(reg.execute("compile_skill", """{"domain":"empty"}""").output.contains("\"status\":\"INCOMPLETE\""))
            assertTrue(reg.execute("run_skill", """{"domain":"none","observations":{"a":"b"}}""").output.contains("no stored skill"))
            // a single success cannot compile -> run reports incomplete
            reg.execute("learn_episode", """{"domain":"one","outcome":"SUCCESS","action":"act","observations":{"a":"1"}}""")
            reg.execute("compile_skill", """{"domain":"one"}""")
            assertTrue(reg.execute("run_skill", """{"domain":"one","observations":{"a":"1"}}""").output.contains("\"reason\":\"incomplete\""))
        } finally {
            dir.deleteRecursively()
        }
    }
}
