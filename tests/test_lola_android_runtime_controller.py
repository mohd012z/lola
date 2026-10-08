"""P40 — Android governing runtime controller gate tests.

Source-level gate: the Kotlin behavior is proven by the JVM unit tests in the
Android APK CI job (no local Android SDK); these tests prove the gate itself
detects the governing layer, the injection seam, and the dumb-host rule — and
fails when any of them regresses.
"""
from __future__ import annotations

from pathlib import Path

from lola_android_runtime_controller import run_android_runtime_controller_smoke

REPO = Path(__file__).resolve().parents[1]


def _check_map(result: dict) -> dict:
    return {c["check"]: c["ok"] for c in result["checks"]}


def test_smoke_passes_on_current_tree():
    r = run_android_runtime_controller_smoke()
    assert r["passed"], r
    assert r["model_calls"] == 0
    m = _check_map(r)
    assert m["controller_owns_router"]
    assert m["injection_seam_registerProviders"]
    assert m["mainactivity_no_direct_router"]
    assert m["bridge_takes_controller"]


def test_missing_controller_fails():
    import tempfile
    with tempfile.TemporaryDirectory() as td:
        tree = Path(td)
        (tree / "android/app/src/main/java/com/msa/lola").mkdir(parents=True)
        (tree / "android/app/src/test/java/com/msa/lola").mkdir(parents=True)
        r = run_android_runtime_controller_smoke(tree)
        m = _check_map(r)
        assert not r["passed"]
        assert not m["controller_file_present"]
        assert not m["controller_owns_router"]
        # the gate must still report the full check list (no crash)
        assert len(r["checks"]) == 13


def test_mainactivity_with_direct_router_fails():
    import tempfile
    with tempfile.TemporaryDirectory() as td:
        tree = Path(td)
        main_dir = tree / "android/app/src/main/java/com/msa/lola"
        test_dir = tree / "android/app/src/test/java/com/msa/lola"
        (main_dir / "runtime").mkdir(parents=True)
        (main_dir / "chat").mkdir(parents=True)
        (test_dir / "runtime").mkdir(parents=True)
        # minimal controller that passes its own checks
        (main_dir / "runtime/LolaRuntimeController.kt").write_text(
            "package com.msa.lola.runtime\n"
            "class LolaRuntimeController(private val local: Any, private val externalProviders: List<AIProvider> = emptyList()) {\n"
            "  @Volatile private var external: List<AIProvider> = externalProviders\n"
            "  fun registerProviders(providers: List<AIProvider>) { external = providers.filter { it.id.isNotBlank() } }\n"
            "  val activeHeavy: Any? = null\n"
            "  val activeSession: Any? get() = activeHeavy\n"
            "  val router = IntelligenceRouter(local, external)\n"
            "  companion object { const val LOCAL_HEAVY_ALREADY_ACTIVE = \"LOCAL_HEAVY_ALREADY_ACTIVE\" }\n"
            "}\n", encoding="utf-8")
        # MainActivity that hand-builds the router -> must fail the dumb-host rule
        (main_dir / "MainActivity.kt").write_text(
            "class MainActivity {\n  fun build() {\n"
            "    val r = IntelligenceRouter(localEngine)\n"
            "  }\n}\n", encoding="utf-8")
        (main_dir / "chat/LolaChatBridge.kt").write_text(
            "class LolaChatBridge(private val controller: LolaRuntimeController) {\n"
            "  fun go() = controller.submit(\"\")\n}\n", encoding="utf-8")
        (test_dir / "runtime/LolaRuntimeControllerTest.kt").write_text(
            "class LolaRuntimeControllerTest {\n"
            "  fun injected_provider_is_used_when_local_unavailable() {}\n"
            "  fun heavy_local_slot_releases_after_completion() {}\n"
            "  fun no_provider_injection_by_default_stays_fail_closed() {}\n}\n", encoding="utf-8")
        r = run_android_runtime_controller_smoke(tree)
        m = _check_map(r)
        assert not m["mainactivity_no_direct_router"], m
        # controller-side checks still pass on the synthetic controller
        assert m["injection_seam_registerProviders"]
        assert not r["passed"]


def test_injection_seam_absent_fails():
    import tempfile
    with tempfile.TemporaryDirectory() as td:
        tree = Path(td)
        main_dir = tree / "android/app/src/main/java/com/msa/lola"
        test_dir = tree / "android/app/src/test/java/com/msa/lola"
        (main_dir / "runtime").mkdir(parents=True)
        (main_dir / "chat").mkdir(parents=True)
        (test_dir / "runtime").mkdir(parents=True)
        (main_dir / "runtime/LolaRuntimeController.kt").write_text(
            "package com.msa.lola.runtime\n"
            "class LolaRuntimeController(private val local: Any) {\n"
            "  val activeSession: Any? = null\n"
            "  val activeHeavy: Any? = null\n"
            "  val router = IntelligenceRouter(local, emptyList())\n"
            "}\n", encoding="utf-8")
        (main_dir / "MainActivity.kt").write_text(
            "class MainActivity { fun build() = LolaRuntimeController(localEngine) }\n",
            encoding="utf-8")
        (main_dir / "chat/LolaChatBridge.kt").write_text(
            "class LolaChatBridge(private val controller: LolaRuntimeController) { fun go() = controller.submit(\"\") }\n",
            encoding="utf-8")
        (test_dir / "runtime/LolaRuntimeControllerTest.kt").write_text(
            "class LolaRuntimeControllerTest {\n"
            "  fun injected_provider_is_used_when_local_unavailable() {}\n"
            "  fun heavy_local_slot_releases_after_completion() {}\n"
            "  fun no_provider_injection_by_default_stays_fail_closed() {}\n}\n", encoding="utf-8")
        r = run_android_runtime_controller_smoke(tree)
        m = _check_map(r)
        assert not m["injection_seam_registerProviders"], m
        assert not m["one_heavy_local_at_a_time"], m
        assert not r["passed"]
