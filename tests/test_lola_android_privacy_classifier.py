"""P44 — Android AUTO privacy classifier gate tests (thread P19E / §3.4).

Source-level gate: the classifier behavior (rules + router integration) is proven
by the JVM tests in the Android APK CI job (no local Android SDK here). These
Python tests prove the GATE itself: it passes on the real tree, fails when a key
rule or the router integration is missing (synthetic roots), and makes 0 model
calls.
"""
from __future__ import annotations

import re
import textwrap
from pathlib import Path

from lola_android_privacy_classifier import run_android_privacy_classifier_smoke

REAL = Path(__file__).resolve().parent.parent

CLS_KT = textwrap.dedent("""
    package com.msa.lola.privacy
    import java.util.regex.Pattern
    sealed class PrivacySensitivity {
        data object Normal : PrivacySensitivity()
        data class Sensitive(val reasons: List<String>) : PrivacySensitivity()
    }
    data class PrivacyRule(val id: String, val pattern: Pattern) { fun matches(t: String) = pattern.matcher(t).find() }
    class PrivacyClassifier(private val rules: List<PrivacyRule> = defaultRules()) {
        fun matchedRules(prompt: String): List<String> = rules.filter { it.matches(prompt) }.map { it.id }
        fun classify(prompt: String): PrivacySensitivity =
            if (matchedRules(prompt).isEmpty()) PrivacySensitivity.Normal
            else PrivacySensitivity.Sensitive(matchedRules(prompt))
        companion object {
            fun defaultRules(): List<PrivacyRule> = listOf(
                PrivacyRule("credential", Pattern.compile("(?i)api[_-]?key|password")),
                PrivacyRule("device-path", Pattern.compile("/storage/emulated|/Users/")),
                PrivacyRule("local-file", Pattern.compile("(?i)\\\\.lcf|file at")),
                PrivacyRule("local-db", Pattern.compile("(?i)\\\\.db|local database")),
                PrivacyRule("private-medical", Pattern.compile("(?i)medical|diagnos")),
                PrivacyRule("private-financial", Pattern.compile("(?i)bank account|salary")),
                PrivacyRule("private-identity", Pattern.compile("(?i)passport|nric")),
            )
        }
    }
""")

ROUTER_KT = textwrap.dedent("""
    package com.msa.lola.engine
    import com.msa.lola.privacy.PrivacyClassifier
    import com.msa.lola.privacy.PrivacySensitivity
    class IntelligenceRouter(private val local: LocalEngine, private val external: List<AIProvider> = emptyList(),
                             private val privacyClassifier: PrivacyClassifier = PrivacyClassifier()) {
        suspend fun generate(request: GenerateRequest, mode: RoutingMode): GenerateResult {
            val localHealth = local.health()
            if (localHealth.ready) return local.generate(request)
            if (mode == RoutingMode.LOCAL_ONLY) {
                throw NoProviderAvailable("Local engine unavailable (LOCAL_ONLY; no cloud fallback)")
            }
            val sensitivity = privacyClassifier.classify(request.prompt)
            if (sensitivity is PrivacySensitivity.Sensitive) { throw LocalPreferred(sensitivity.reasons) }
            val candidates = external
            if (candidates.isEmpty()) throw NoProviderAvailable("No AI provider available (local down, no external configured)")
            return candidates.first().generate(request)
        }
    }
""")

STATE_KT = textwrap.dedent("""
    package com.msa.lola.engine
    class LocalPreferred(reasons: List<String>) : RuntimeException("Local-preferred: " + reasons)
""")

CLS_T_KT = textwrap.dedent("""
    package com.msa.lola.privacy
    class PrivacyClassifierTest {
        fun credential_shaped_string_is_sensitive() {}
        fun device_path_is_sensitive() {}
        fun private_document_is_sensitive() {}
        fun local_db_content_is_sensitive() {}
        fun normal_prompt_is_not_sensitive() {}
        fun sensitive_prompt_local_down_auto_never_uploads() { assertEquals(0, cloud.posts) }
        fun normal_prompt_local_down_auto_falls_back_to_cloud() { assertEquals(1, cloud.posts) }
        fun local_ready_serves_sensitive_without_cloud() {}
    }
""")


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    _write(tmp, "android/app/src/main/java/com/msa/lola/privacy/PrivacyClassifier.kt", CLS_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/engine/IntelligenceRouter.kt", ROUTER_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/engine/ProviderState.kt", STATE_KT)
    _write(tmp, "android/app/src/test/java/com/msa/lola/privacy/PrivacyClassifierTest.kt", CLS_T_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_privacy_classifier_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_privacy_classifier_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_missing_classifier_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    (root / "android/app/src/main/java/com/msa/lola/privacy/PrivacyClassifier.kt").unlink()
    r = run_android_privacy_classifier_smoke(root)
    assert r["passed"] is False


def test_router_without_privacy_gate_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/IntelligenceRouter.kt"
    s = p.read_text()
    s = re.sub(r".*val sensitivity = privacyClassifier\.classify\(request\.prompt\).*\n", "", s)
    s = re.sub(r".*if \(sensitivity is PrivacySensitivity\.Sensitive\) \{ throw LocalPreferred\(sensitivity\.reasons\) \}.*\n", "", s)
    p.write_text(s, encoding="utf-8")
    r = run_android_privacy_classifier_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["router_local_preferred_gate"] is False
    assert r["passed"] is False


def test_classifier_missing_a_rule_category_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/privacy/PrivacyClassifier.kt"
    s = p.read_text().replace('PrivacyRule("local-db", Pattern.compile("(?i)\\\\.db|local database")),\n', "")
    p.write_text(s, encoding="utf-8")
    r = run_android_privacy_classifier_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["classifier_rule_categories"] is False
    assert r["passed"] is False
