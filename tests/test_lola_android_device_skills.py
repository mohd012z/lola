"""On-device skill learning gate tests.

Source-level gate (no local Android SDK): passes on the real tree and on a
synthetic tree carrying the P10-mirror wiring; fails when the store-backed
learning tools, the P10 compile shape, or the composition-root injection are
removed. 0 model calls. The JVM behavior tests (DeviceSkillTest: P10 parity,
store round-trip, tool surface, no-inference reuse) run in the Android APK job.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_device_skills import run_android_device_skills_smoke

REAL = Path(__file__).resolve().parent.parent

SKILL_KT = textwrap.dedent("""\
    package com.msa.lola.brain

    data class SkillEpisode(val episodeId: String, val outcome: String, val action: String, val observations: Map<String, String>)
    data class DeviceSkillStep(val kind: String, val key: String? = null, val expected: String? = null, val value: String? = null)
    data class DeviceSkill(
        val domain: String,
        val status: String,
        val episodeIds: List<String>,
        val successEpisodeIds: List<String>,
        val conditions: List<Pair<String, String>>,
        val diagnosis: String,
        val recoveryAction: String,
        val steps: List<DeviceSkillStep>,
    )
    data class DeviceSkillRunResult(val success: Boolean, val diagnosis: String?, val action: String?, val reason: String)

    object DeviceSkillCompiler {
        private val SUCCESS = setOf("SUCCESS")
        private val FAILURE = setOf("FAILED", "FALSIFIED")
        fun compile(episodes: List<SkillEpisode>, domain: String): DeviceSkill {
            val successes = episodes.filter { it.outcome in SUCCESS }
            if (successes.size < 2) return DeviceSkill(domain, "INCOMPLETE", emptyList(), emptyList(), emptyList(), "", "", emptyList())
            return DeviceSkill(domain, "COMPILED", emptyList(), emptyList(), emptyList(), "", "", listOf(
                DeviceSkillStep("check"), DeviceSkillStep("diagnose"), DeviceSkillStep("recover"),
            ))
        }
        fun run(skill: DeviceSkill, domain: String, observations: Map<String, String>): DeviceSkillRunResult {
            if (domain != skill.domain) return DeviceSkillRunResult(false, null, null, "domain_mismatch")
            if (!skill.compiled) return DeviceSkillRunResult(false, null, null, "incomplete")
            if (observations.isEmpty()) return DeviceSkillRunResult(false, null, null, "unobserved")
            if (observations.any { it.value != "ok" }) return DeviceSkillRunResult(false, null, null, "condition_not_met")
            return DeviceSkillRunResult(true, skill.diagnosis, skill.recoveryAction, "applied")
        }
    }
    """)

STORE_KT = textwrap.dedent("""\
    package com.msa.lola.brain

    import java.io.File

    class SkillStore(private val root: File) {
        fun remember(episodes: List<SkillEpisode>) {}
        fun episodes(): List<SkillEpisode> = emptyList()
        fun saveSkill(skill: DeviceSkill) {}
        fun skills(): List<DeviceSkill> = emptyList()
        fun skill(domain: String): DeviceSkill? = null
        private val episodesFile = File(root, "episodes.json")
        private val skillsFile = File(root, "skills.json")
        private fun load(): List<SkillEpisode> = try {
            emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }
    """)

REGISTRY_KT = textwrap.dedent("""\
    package com.msa.lola.brain

    class LolaToolRegistry(
        private val localEngine: LocalEngine,
        private val memory: ConversationMemory = ConversationMemory(),
        private val skills: SkillStore? = null,
    ) {
        fun build(): ToolRegistry = ToolRegistry().apply {
            register(ToolSpec(name = "local_answer", description = "", parameters = "{}"), ToolHandler { "local engine not ready" })
            register(ToolSpec(name = "recall", description = "", parameters = "{}"), ToolHandler { memory.contextFor("next") })
            skills?.let { store ->
                register(ToolSpec(name = "learn_episode", description = "", parameters = "{}"), ToolHandler { "ok" })
                register(ToolSpec(name = "compile_skill", description = "", parameters = "{}"), ToolHandler { "ok" })
                register(ToolSpec(name = "run_skill", description = "", parameters = "{}"), ToolHandler { "ok" })
            }
        }
    }
    """)

AGENT_KT = textwrap.dedent("""\
    package com.msa.lola.brain

    class BrainToolAgent(
        private val cloud: AIProvider,
        private val local: LocalEngine,
        private val memory: ConversationMemory = ConversationMemory(),
        private val maxRounds: Int = 8,
        private val skills: SkillStore? = null,
    ) {
        suspend fun answer(prompt: String, cancellation: Cancellation = Cancellation.NONE, onEvent: (suspend (AgentEvent) -> Unit)? = null): BrainToolAnswer {
            val registry = if (skills == null) {
                LolaToolRegistry(local, memory).build()
            } else {
                LolaToolRegistry(local, memory = memory, skills = skills).build()
            }
            return BrainToolAnswer("x", "local", "DONE", 0, emptyList())
        }
    }
    """)

CONTROLLER_KT = textwrap.dedent("""\
    package com.msa.lola.runtime

    class LolaRuntimeController(
        private val local: LocalEngine,
        private val externalProviders: List<AIProvider> = emptyList(),
        private val skills: com.msa.lola.brain.SkillStore? = null,
    ) {
        data class AgentRuntimeAnswer(val session: InferenceSession, val result: BrainToolAnswer)
        suspend fun submitAgent(prompt: String, onEvent: (suspend (AgentEvent) -> Unit)? = null): AgentRuntimeAnswer {
            val clean = prompt.trim()
            val token = Cancellation()
            val cloud: AIProvider = externalProviders.firstOrNull() ?: stub
            val agentMemory = ConversationMemory()
            val answer = if (skills == null) {
                BrainToolAgent(cloud, local).answer(clean, token, onEvent)
            } else {
                BrainToolAgent(cloud, local, memory = agentMemory, skills = skills).answer(clean, token, onEvent)
            }
            return AgentRuntimeAnswer(session, answer)
        }
    }
    """)

ACTIVITY_KT = textwrap.dedent("""\
    package com.msa.lola

    import com.msa.lola.brain.SkillStore
    import java.io.File

    class MainActivity : ComponentActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            val localEngine = GgufLocalEngine()
            val skillStore = SkillStore(File(filesDir, "skills"))
            val controller = LolaRuntimeController(localEngine, skills = skillStore)
            setContent { MaterialTheme { } }
        }
    }
    """)

SKILL_T_KT = textwrap.dedent("""\
    package com.msa.lola.brain

    class DeviceSkillTest {
        @Test fun `compiles conditions diagnosis and recovery from episodes`() {}
        @Test fun `runs compiled skill applied condition-not-met and unobserved`() {}
        @Test fun `fails closed with fewer than two successes`() {}
        @Test fun `store round-trips episodes and skills deterministically`() {}
        @Test fun `learn compile and run through the tools with no inference`() {}
        @Test fun `no store keeps exactly the two pre-change tools`() {}
    }
    """)


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    base = "android/app/src"
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/DeviceSkill.kt", SKILL_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/SkillStore.kt", STORE_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/LolaToolRegistry.kt", REGISTRY_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/BrainToolAgent.kt", AGENT_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/runtime/LolaRuntimeController.kt", CONTROLLER_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/MainActivity.kt", ACTIVITY_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/brain/DeviceSkillTest.kt", SKILL_T_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_device_skills_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_device_skills_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_missing_skill_module_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    (root / "android/app/src/main/java/com/msa/lola/brain/DeviceSkill.kt").unlink()
    r = run_android_device_skills_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["skill_compile_common_and_conditions"] is False


def test_registry_without_learning_tools_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/brain/LolaToolRegistry.kt"
    p.write_text(REGISTRY_KT.replace('"learn_episode"', '"learn_episode_x"'), encoding="utf-8")
    r = run_android_device_skills_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["registry_learning_tools"] is False


def test_agent_without_store_threading_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/brain/BrainToolAgent.kt"
    p.write_text(AGENT_KT.replace("if (skills == null)", "if (true)"), encoding="utf-8")
    r = run_android_device_skills_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["agent_threads_store_into_registry"] is False


def test_activity_without_store_injection_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/MainActivity.kt"
    p.write_text(ACTIVITY_KT.replace('SkillStore(File(filesDir, "skills"))', "SkillStore(File(filesDir, \"nope\"))"), encoding="utf-8")
    r = run_android_device_skills_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["activity_builds_store_from_filesdir"] is False


def test_activity_with_knowledge_preserves_skill_injection(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/MainActivity.kt"
    expanded = ACTIVITY_KT.replace("skills = skillStore)", "skills = skillStore, knowledge = knowledgeCascade)")
    p.write_text(expanded, encoding="utf-8")
    assert run_android_device_skills_smoke(root)["passed"]
    p.write_text(expanded.replace("skills = skillStore, ", ""), encoding="utf-8")
    checks = {c["check"]: c["ok"] for c in run_android_device_skills_smoke(root)["checks"]}
    assert not checks["activity_builds_store_from_filesdir"]
