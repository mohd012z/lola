#!/usr/bin/env python3
r"""
Lola master launcher.

Examples:
    python lola.py "C:\Apps\sample.apk"
    python lola.py --target "C:\Projects\MyApp"
    python lola.py "C:\Apps\sample.apk" --mode /apkpermissions
    python lola.py --cognitive-smoke
    python lola.py --cognitive-loop-smoke
    python lola.py --tiny-beast-smoke
    python lola.py --tiny-beast-benchmark benchmark.json
    python lola.py --controlled-transfer-benchmark
    python lola.py --historical-replay-scanner-cwd
    python lola.py --historical-transfer-benchmark
    python lola.py --prospective-transfer-prereg
    python lola.py --prospective-holdout-observe workflow-event.json --holdout-observation-output observation.json
    python lola.py --prospective-holdout-lock candidate.json --holdout-lock-output selection-lock.json
    python lola.py --prospective-transfer-result result.json
"""

from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
from pathlib import Path
from lola_library import register_target, set_plan, complete_scan, catalog


ROOT = Path(__file__).resolve().parent


def run(cmd: list[str]) -> int:
    print("\nLOLA MASTER")
    print("Command:", " ".join(f'"{x}"' if " " in x else x for x in cmd))
    print()
    return subprocess.call(cmd)


def normalize_mode(mode: str | None, is_apk: bool) -> str:
    if not mode:
        return "/apk360" if is_apk else "/360"
    if not mode.startswith("/"):
        mode = "/" + mode
    if is_apk and not mode.startswith("/apk"):
        return "/apk360"
    return mode


def run_apk(args: argparse.Namespace, target: Path) -> int:
    analyzer = ROOT / "analyze-apk.py"
    report_builder = ROOT / "build-apk-report.py"

    if not analyzer.exists():
        raise SystemExit(f"Missing APK analyzer: {analyzer}")
    if not report_builder.exists():
        raise SystemExit(f"Missing APK report builder: {report_builder}")

    mode = normalize_mode(args.mode, True)
    allowed_checks={x["id"] for x in catalog()["apkPlan"]}
    checks=[x.strip() for x in (args.checks or "").split(",") if x.strip() in allowed_checks]
    if not checks:
        checks=[x["id"] for x in catalog()["apkPlan"] if x.get("default")]
    if args.decompile and "decompile" not in checks:
        checks.append("decompile")
    target_record=register_target(target,target.name)
    if "store_target" in checks:
        set_plan(target_record["id"],checks,mode,{
            "decompile":args.decompile,"keepDecompiled":args.keep_decompiled,"cleanup":args.cleanup
        })
    analysis = Path(args.apk_analysis).resolve()
    html_report = Path(args.apk_report).resolve()

    cmd = [
        sys.executable,
        str(analyzer),
        str(target),
        "--output",
        str(analysis),
        "--checks",
        ",".join(checks),
    ]
    if args.decompile:
        cmd.append("--decompile")
    if args.keep_decompiled:
        cmd.append("--keep-extracted")

    rc = run(cmd)
    if rc != 0:
        return rc

    rc = run(
        [
            sys.executable,
            str(report_builder),
            "--input",
            str(analysis),
            "--output",
            str(html_report),
            "--mode",
            mode,
        ]
    )
    if rc != 0:
        return rc

    print("APK ANALYSIS:", analysis)
    print("APK VISUAL  :", html_report)
    try:
        analysis_data=json.loads(analysis.read_text(encoding="utf-8-sig"))
    except Exception:
        analysis_data={}
    if "store_target" in checks:
        complete_scan(
            target_record["id"],"complete",mode,checks,analysis_data,
            {"analysis":str(analysis),"report":str(html_report)}
        )

    if not args.no_open:
        try:
            import webbrowser
            webbrowser.open(html_report.as_uri())
        except Exception as exc:
            print("Could not open report automatically:", exc)

    if args.cleanup:
        decompiled = ROOT / ".lola-apk" / "decompiled"
        if decompiled.exists():
            shutil.rmtree(decompiled, ignore_errors=True)
            print("CLEANUP     :", decompiled)

    return 0


def find_powershell() -> str | None:
    return shutil.which("pwsh") or shutil.which("powershell") or shutil.which("powershell.exe")


def run_project(args: argparse.Namespace, target: Path) -> int:
    ps = find_powershell()
    scanner = ROOT / "scan-security.ps1"

    if not scanner.exists():
        raise SystemExit(f"Missing project scanner: {scanner}")
    if not ps:
        raise SystemExit(
            "Project/folder scanning currently uses scan-security.ps1. "
            "Install PowerShell 7 (pwsh) or run Lola on Windows."
        )

    mode = normalize_mode(args.mode, False)

    cmd = [
        ps,
        "-NoProfile",
        "-ExecutionPolicy",
        "Bypass",
        "-File",
        str(scanner),
        str(target),
        "-Mode",
        mode,
    ]

    if args.resolve_urls:
        cmd.append("-ResolveUrls")
    if args.live_monitor:
        cmd.append("-LiveMonitor")
    if args.capture_all_code:
        cmd.append("-CaptureAllCode")
    if args.copy_public_certs:
        cmd.append("-CopyPublicCerts")
    if args.cleanup:
        cmd.append("-CleanupLolaTemp")
    if args.no_persist_events:
        cmd.append("-NoPersistEvents")
    if args.no_open:
        cmd.append("-NoOpen")

    return run(cmd)


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(
        description="Lola master target launcher for APKs and source/project targets."
    )

    p.add_argument(
        "target_positional",
        nargs="?",
        help="Target APK, source file, or project/folder.",
    )
    p.add_argument(
        "--target",
        dest="target_option",
        help="Target APK, source file, or project/folder. Overrides positional target.",
    )
    p.add_argument(
        "--mode",
        default=None,
        help="Mode such as /apk360, /apkpermissions, /360, /deep-dive, /anonymus.",
    )
    p.add_argument(
        "--cognitive-smoke",
        action="store_true",
        help="Run the deterministic offline S0 sovereign cognitive smoke test.",
    )
    p.add_argument(
        "--cognitive-loop-smoke",
        action="store_true",
        help="Run the end-to-end offline smoke of the New LOLA cognitive loop (triage, radar, novelty gate, planner, flow, governor).",
    )
    p.add_argument(
        "--cognitive-loop",
        help="Run the New LOLA cognitive loop on a real input JSON file (question + optional verified_state/inspectable/inventory/frozen_idea/external_hits/prediction/observed); prints the report JSON.",
    )
    p.add_argument(
        "--cognitive-entry",
        help="Run one raw human input through the full cognitive entry: Interaction Gateway (normalize + default-deny gate) -> KIPEnvelope -> cognitive loop -> answer + /flow + epistemic fuse. Input JSON: {transport, raw, actor: {actor_id, trust_class, granted_scopes[]}, session_id, capability?, verified_state?, inspectable?, inventory?, frozen_idea?, external_hits?, prediction?, observed?}.",
    )
    p.add_argument(
        "--full-chain-smoke",
        action="store_true",
        help="Run the cross-module full-chain smoke: the single end-to-end proof that HUMAN -> GATEWAY -> KIPEnvelope -> loop -> fuse holds together (sovereign answer, default-deny-before-cognition, novelty-before-external fuse, prediction-error edge, determinism).",
    )
    p.add_argument(
        "--stack-verify",
        action="store_true",
        help="Re-verify the merged New LOLA stack: import every cognitive module and re-run the full-chain smoke + a delta-observe cycle. The single post-merge 'the chain holds together' check.",
    )
    p.add_argument(
        "--code-intel-smoke",
        action="store_true",
        help="Run the deterministic Code Intelligence smoke test (incremental SQLite CodeGraph + FTS5 retrieval + context compiler) on a synthetic tree — zero models.",
    )
    p.add_argument(
        "--candidate-smoke",
        action="store_true",
        help="Run the NovelCandidate v1 acceptance smoke: immutable candidates, structural fingerprints, state machine (VERIFIED only via observed episodes), deterministic operators, and the two-run learning test (run #2 suppresses the structure that failed in run #1) — zero models.",
    )
    p.add_argument(
        "--causal-graph-smoke",
        action="store_true",
        help="Run the Causal Delta x CodeGraph smoke: first-divergence localization of an expected chain against observed per-step statuses over the deterministic CodeGraph, with zero-model repair hypotheses (UNRESOLVED_SYMBOL / MISSING_IMPORT / SAME_FILE_DEFINITION / CHECK_MISMATCH) and the FAST-CODE reverse lookup — zero models.",
    )
    p.add_argument(
        "--concurrent-learning-smoke",
        action="store_true",
        help="Run the concurrent learning bus smoke: thread-safe ingestion with exact dedupe, bounded ordered draining, and the single-writer bridge into the governed learning gate (OBSERVED/INFERRED/IMAGINED never self-promote; model-sourced capped at CANDIDATE layer) — zero models.",
    )
    p.add_argument(
        "--lks-smoke",
        action="store_true",
        help="Run the LOLA Knowledge Store (LKS) smoke: form-invariant semantic dedup with repetition-as-counter, Law 1 at the storage boundary (only E3-E6 evidence may verify/falsify an atom), ConflictSets (contradictions never averaged away), export policy gate, LOLAKS container round-trip with CRC + version gating, and BASE + DELTA + compact equivalence — zero models.",
    )
    p.add_argument(
        "--model-tiers-smoke",
        action="store_true",
        help="Run the model-tier dispatch contract smoke: registration = ladder visibility (unregistered tiers invisible to smallest_capability), cheapest-first ordering, same-rung-only fallback (never a higher rung), remote-requires-network, per-tier budget gate, zero model calls.",
    )
    p.add_argument(
        "--gguf-smoke",
        action="store_true",
        help="Run the GGUF reader + model store smoke: header/metadata/tensor-descriptor parse (201 tensors), bad-magic and truncation rejection, deterministic writer inverse, and the import/list/get/remove store round-trip with sha256 provenance — zero model calls.",
    )
    p.add_argument(
        "--envelope-smoke",
        action="store_true",
        help="Run the capability envelope smoke: one kernel / same protocol / same evidence / same memory model across the portable (android), universal (web) and heavy (desktop) runtimes; the envelope changes reachable ladder rungs with what the runtime registers (imported GGUF, network, human) and composes with the shared smallest_capability ladder — zero model calls.",
    )
    p.add_argument(
        "--preferences-smoke",
        action="store_true",
        help="Run the preferences + profiles smoke: range-checked editable parameters (font size, TTS rate, chat style, template, instruction), named save/list/get/remove profiles with atomic writes, active-profile fallback, corrupt-file tolerance — zero model calls.",
    )
    p.add_argument(
        "--lcf-cee-smoke",
        action="store_true",
        help="Run the S0 LCF+CEE proof: deterministic causal root-cause diagnosis (battery -> fuse -> motor) over the logical SQLite cognitive store with five CEE operators, fused to an OBSERVED verdict — zero neural calls, zero external calls, no network required.",
    )
    p.add_argument(
        "--structural-transfer-smoke",
        action="store_true",
        help="Run the P5 structural transfer gate: the S0 causal operator must diagnose unseen renamed chains (mains -> breaker -> pump, hydraulic_supply -> valve -> actuator) with zero entity-name overlap with the taught chain, and fail closed (UNKNOWN / AMBIGUOUS) on unobserved or ambiguous topology — zero model calls.",
    )
    p.add_argument(
        "--immunity-smoke",
        action="store_true",
        help="Run the P6 immune/evidence admission gate: external info reaches trusted knowledge only past temporal validity, scope binding, lineage independence, conditional contradiction (active in-scope cuts; expired/out-of-scope neutralized) and the epistemic fuse — defaults deny, fail-closed, deterministic, zero model calls.",
    )
    p.add_argument(
        "--adaptive-execution-smoke",
        action="store_true",
        help="Run the P7 Adaptive Execution Fabric routing gate on SIMULATION device profiles (weak_phone/mid_phone/high_phone/home_server): capability vector (cpu/ram/gpu/npu/storage/thermal/battery/network independent), dynamic-state policy change (same device hot+low-battery vs cool+charging routes differently), RESTRICTED_LOCAL policy boundary, and smallest-capability agent selection — no hardware, zero model calls, no network.",
    )
    p.add_argument(
        "--trusted-edge-smoke",
        action="store_true",
        help="Run the P8 trusted-edge round-trip gate: phone -> authenticated edge -> TaskState -> remote agent -> CandidateIR -> phone fuse/admission. The server never modifies trusted memory directly (remote writes are refused; only the phone commits ADMITTED candidates). Zero model calls, no network, deterministic.",
    )
    p.add_argument(
        "--neural-fallback-smoke",
        action="store_true",
        help="Run the P9 neural-fallback gate: GapPackage (bounded cognitive surface, section 30) -> tiny encoder (deterministic tokens/latency/RAM/energy measures, bounded truncation) -> neural engine seam that receives ONLY the canonical package -> prose normalized to a CandidateIR (claims/hypotheses/actions/assumptions) and discarded from the reasoning path (section 31). Budgets (max_external_calls/max_retries/max_reasoning_depth) fail closed. Zero real neural/network calls: the engine is a seam, neural_calls is a count.",
    )
    p.add_argument(
        "--knowledge-compiler-smoke",
        action="store_true",
        help="Run the P10 Knowledge Compiler gate: episodes -> common structure -> exceptions -> candidate skill -> run -> transfer -> regression. Compiles COMPETENCE (causal topology, discriminating tests, failure recovery), not a text summary. Deterministic, zero model calls.",
    )
    p.add_argument(
        "--learn-once-smoke",
        action="store_true",
        help="Run the P11 learn-once/reuse cognition proof: train with external intelligence allowed (P9 engine, counted on the cloud channel), compile local competence (P10), SEAL the IntelligenceGate (internet/cloud/GGUF physically/logically off), then REUSE on an unseen scenario set asserting zero intelligence-channel calls. First meaningful LOLA cognition proof. Deterministic, no real network/model.",
    )
    p.add_argument(
        "--mobile-opt-smoke",
        action="store_true",
        help="Run the P12 mobile-optimization gate (only after cognition is proven — P11): SQLite optimize (WAL/NORMAL/mmap + integer rowid skill IDs), binary packed-graph LCF (checksummed), bounded LRU hot skill cache, incremental reasoning (order-invariant query fingerprint), and cognitive bytecode (check/diagnose/recover program). A performance layer over P0-P11 — it never changes what a skill reasons. Deterministic, zero model calls.",
    )
    p.add_argument(
        "--android-runtime-smoke",
        action="store_true",
        help="Run the P17 Android native runtime gate (thread §25 P17 / Phase D): the ON-DEVICE cognitive runtime. Loads a P16 .lcf, executes the P15 bytecode under the mobile envelope (only the skill segment is held), and routes honestly per the P18 S10 ownership + the device capability vector + dynamic state. The CEE is the L0 deterministic agent (runs on every device, 0 neural calls — 'structured knowledge + CEE performs useful cognition WITHOUT GGUF'); GGUF is the L5/L7 neural agent (routed via the adaptive ladder, not assumed): mid_phone cedes free_language to local GGUF (L5), weak_phone escalates to cloud (L7), thermal throttling / low battery block L5. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-runtime-controller-smoke",
        action="store_true",
        help="Run the P40 Android governing runtime controller gate (thread P19A; architecture docs/superpowers/specs/android-cloud-provider-injection-v1.md). Source-level gate over the Kotlin tree: com.msa.lola.runtime.LolaRuntimeController is the stable orchestration boundary between the UI and every provider — it OWNS the IntelligenceRouter (nothing else may construct it), exposes the P19C injection seam (registerProviders on a volatile, blank-id-rejected provider set), and tracks each request as an InferenceSession (requestId/mode/outcome, one heavyweight local generation at a time). MainActivity is a dumb host composing through the controller; LolaChatBridge talks to the controller, not a raw router. The Kotlin behavior is proven by the JVM unit tests in the Android APK CI job (no local Android SDK); this gate proves the governing layer is present and wired. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-credentials-smoke",
        action="store_true",
        help="Run the P41 Android secure provider credentials gate (thread P19B; architecture docs/superpowers/specs/android-cloud-provider-injection-v1.md §3). Source-level gate over the Kotlin two-store split: security/KeystoreCipher (AES/GCM/NoPadding envelope — version||IV||ciphertext, fresh SecureRandom IV per encryption, fail-closed CipherEnvelopeException, key material behind the KeystoreKeyProvider seam) + security/SecretStore (per-provider token envelope, app-private file, LOLA-SECRETS-V1 magic, token never plaintext on disk) + data/ProviderConfigRepository (DataStore holds ONLY non-secret config: id/baseUrl/model/enabled — the token is never a DataStore key or field). JVM tests for all three run in the Android APK job (no local SDK); DataStore repository test is Robolectric. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-provider-factory-smoke",
        action="store_true",
        help="Run the P42 Android provider factory + real injection gate (thread P19C; architecture docs/superpowers/specs/android-cloud-provider-injection-v1.md §5/§8/§10). Source-level gate over the cloud-injection proper: cloud/ProviderFactory (the single construction point — builds OpenAiCompatibleProvider from (ProviderConfig, token) via an injectable ProviderTransport seam; skips disabled / blank-token / non-https providers) + runtime/LolaCloudInjector (the one place that pairs repo+secrets+factory into controller.registerProviders) + MainActivity (dumb composition root — calls the injector, never builds a provider, never touches the router) + security/AndroidKeyStoreKeyProvider (on-device Keystore binding: non-exportable AES-256-GCM under lola.credential.master) + brain/EngineProviderAdapter (engine.AIProvider -> brain.ExternalProvider convergence) + settings/LolaProviderSettingsScreen (masked token + test-connection) + chat entry point. JVM tests (transport-seam answers-a-chat, injected provider serves a request when local is down, adapter, Keystore round-trip) run in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-minda-defaults-smoke",
        action="store_true",
        help="Run the Minda default cloud-provider gate (follow-up to P42; spec docs/superpowers/specs/minda-provider-default-v1.md). Source-level gate proving the settings prefill defaults to the team's self-hosted OpenAI-compatible endpoint (cloud/MindaProviderDefaults: https://minda.cyberaman.my/v1, model llm_model_fp8) instead of the paid api.openai.com default, while the explicit-Save injection invariant is intact (a provider is only injected after the user saves an enabled config + non-blank token). Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-multi-turn-smoke",
        action="store_true",
        help="Run the Minda multi-turn gate (follow-up to P42; spec docs/superpowers/specs/multi-turn-messages-v1.md). Source-level gate proving the provider sends a REAL messages[] array (system + each retained user/assistant turn as its own entry + the current prompt as the final user message) instead of collapsing history into one string, that the brain seam (ConversationMemory.historyFor -> BrainOrchestrator -> ExternalBrainRequest.history -> EngineProviderAdapter -> GenerateRequest.history) is wired, and that when history is present the legacy system=context is suppressed (no double-send). Backward compatible: empty history emits the exact pre-multi-turn shape. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-tool-calls-smoke",
        action="store_true",
        help="Run the Minda tool/function-calling gate (follow-up to P42; spec docs/superpowers/specs/tool-calling-v1.md). Source-level gate proving the ENGINE tool-calling contract: ToolSpec/ToolCall types, GenerateRequest.tools/GenerateResult.toolCalls (default empty), the provider serializes tools into the payload (only when non-empty) and parses tool_calls, and an answer with empty content but a tool call is VALID (fixes the prior InvalidResponse-on-empty-content bug that made tool calling impossible). The brain seam threads request.tools -> provider and provider.toolCalls -> ExternalBrainResponse (with a readable text marker for a pure tool-call answer). The tool registry + execute-and-retry agent loop are a later slice. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-tool-agent-smoke",
        action="store_true",
        help="Run the tool registry + agent loop gate (follow-up to #203; spec docs/superpowers/specs/tool-agent-loop-v1.md). Source-level gate proving the AGENTIC half of tool calling: engine/ToolRegistry (ToolHandler SAM, ToolExecutionResult with ok/error, register/specs/has/execute dispatch, unknown-tool + handler-exception errors, 4 deterministic builtIns) + engine/ToolCallAgent (the execute-and-retry loop: bounded by maxRounds, DONE/MAX_ROUNDS/CANCELLED statuses, cancellation check between rounds, assistant tool-call + bound tool-result messages appended, toolCalls accumulated, transcript returned) + the provider's verbatim messages[] path (tool_call_id on tool messages, tool_calls on assistant messages). Wiring the agent into the brain/UI is a later slice. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-brain-tool-agent-smoke",
        action="store_true",
        help="Run the brain tool-agent gate (follow-up to #205; spec docs/superpowers/specs/brain-tool-agent-v1.md). Source-level gate proving the agent is wired into lola's BRAIN with REAL lola tools: brain/LolaToolRegistry (local_answer -> on-device GGUF engine: cloud plans, local executes; recall -> conversation memory; not-ready/empty as a result, not a throw) + brain/BrainToolAgent (runs the #205 ToolCallAgent with the lola registry; LOCAL_ONLY privacy invariant: cloud-not-ready answers on-device and NEVER uploads the prompt; both-down is a controlled LOCAL_DOWN; CANCELLED propagation; BrainToolAnswer via/status). This is the piece that makes lola a chat agent. Wiring it into the chat UI (the 'let lola call tools' screen mode) is a later slice. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-agent-ui-smoke",
        action="store_true",
        help="Run the Phase A agent-UI gate (follow-up to #206; spec docs/superpowers/specs/agent-ui-phase-a-v1.md). Source-level gate proving the merged brain tool-agent is now USER-FACING in the existing chat screen: engine/AgentEvent (coarse progress: ROUND/TOOL_CALL/TOOL_RESULT/SERVE_LOCAL/AGENT_DONE) + engine/ToolCallAgent.run optional onEvent (null = no-op, byte-for-byte prior behavior) + brain/BrainToolAgent threading onEvent (SERVE_LOCAL/AGENT_DONE) + runtime/LolaRuntimeController.submitAgent (agent mode with the SAME lifecycle contract as submit — session row, per-request token, Stop/cancelAll — routed through BrainToolAgent; AgentRuntimeAnswer) + chat/LolaChatBridge.submitAgent (withContext(Dispatchers.Default) — the ANR guard, since local_answer bridges the suspend GGUF engine with runBlocking — + main-thread event hop + ChatBridgeState.Ready(agent=AgentInfo) with the tool trace) + chat/LolaLiveChatScreen (Agent toggle superseding the routing chips, live 'round N • calling tool' progress under the spinner, AGENT provenance card via/status/rounds + tools the model called, Run/Send). JVM tests (event emission, submitAgent delegation + trace, cloud-down no-upload, LOCAL_DOWN, the Dispatchers.Main hop via Robolectric) run in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-provider-state-smoke",
        action="store_true",
        help="Run the P43 Android provider state machine + typed results gate (thread P19D; architecture docs/superpowers/specs/android-cloud-provider-injection-v1.md §4/§9). Source-level gate over the provider state machine: engine/ProviderState (UNCONFIGURED→CONFIGURED→REACHABLE→AUTHENTICATED→READY + AUTH_FAILED/RATE_LIMITED/TIMEOUT/NETWORK_UNAVAILABLE/MISCONFIGURED/SERVER_ERROR; isReady only for READY; isReachable for the reached set; isWorthAttempting attempt policy that excludes AUTH_FAILED — '401 → no retry') + sealed FailureKind/ProviderFailure typed results (replaces check()/error() crashes) + nextStateFor (transient keeps reachability, auth clears it) + classifyProviderFailure. engine/OpenAiCompatibleProvider now TRACKS state (starts CONFIGURED, honest health = state not a constant true, becomes READY only after a real successful round-trip, transitions on typed failure). engine/IntelligenceRouter is attempt-based (pickExternal), LOCAL_ONLY never touches external (privacy), catches typed ProviderFailure. runtime/LolaRuntimeController maps ProviderFailure to a typed session outcome (rethrown; NoProvider stays FAILED for P40 compat). Falsification suite (local-only=0 outbound, configured-not-ready, timeout/auth/rate states, no-retry-on-401, no-provider controlled error) runs in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--privacy-classifier-smoke",
        action="store_true",
        help="Run the P44 Android AUTO privacy classifier gate (thread P19E; architecture docs/superpowers/specs/android-cloud-provider-injection-v1.md §3.4/§9.4). Source-level gate over the local-first policy: privacy/PrivacyClassifier (a deterministic, data-driven sensitivity classifier — NO AI — that flags credential-shaped strings, device paths, local file/DB contents, and private medical/financial/identity documents as local-preferred, with every matched reason reported) + engine/IntelligenceRouter integration (AUTO + local-down + SENSITIVE prompt -> a controlled LocalPreferred outcome, never a silent cloud upload; NORMAL prompt keeps cloud-fallback; LOCAL_ONLY still returns before the classifier — network-DENY, not a preference) + engine.LocalPreferred as a controlled, non-provider outcome. JVM tests (rule categories + router integration: sensitive never uploads, normal falls back, local-ready serves local-first) run in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-lifecycle-cancellation-smoke",
        action="store_true",
        help="Run the P45 Android lifecycle + cancellation hardening gate (thread P19E; architecture docs/superpowers/specs/android-cloud-provider-injection-v1.md §6/§9). Source-level gate over the request-lifecycle invariants: engine/Cancellation (a per-request token, plain JVM, no Android) + engine/ProviderTransport post(url, headers, body, Cancellation) with the real UrlConnectionTransport ABORTING the live connection on cancel (Stop reaches the socket) + OpenAiCompatibleProvider/GgufLocalEngine/IntelligenceRouter threading the token (a Stop propagates as a typed Cancelled, not a provider to fail over) + runtime/LolaRuntimeController owning stopCurrent()/cancelAll() with a per-request token and a CANCELLED session outcome + model/AndroidModelLoader cancelling the superseded session on model switch + chat Stop button + DisposableEffect cancelAll on screen dispose (no stale state). JVM falsification tests (stop aborts transport, CANCELLED outcome, stale-safe, cancelAll, model-switch cancels previous) run in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-cee-integration-smoke",
        action="store_true",
        help="Run the P46 Android CEE / LCF Runtime integration gate (thread P19F; architecture docs/superpowers/specs/android-cloud-provider-injection-v1.md — the THIRD local pillar: CEE → GGUF → cloud only if all local unavailable). Source-level gate over: cee/ (a PURE-JVM Kotlin port of the P17 CEE core — CognitiveStore + Blackboard + 5 deterministic operators, the causal tracer FAILS CLOSED on CYCLE/AMBIGUOUS/DEPTH_LIMIT, the 'no guess' invariant) + cee/CeeEngine (bridges the core into the LocalEngine contract: READY only when the store is non-empty, answers a prompt ONLY when it maps to validated store content, deterministic evidence-cited answer, never fabricates) + runtime/LolaRuntimeController treating CEE as the FIRST local tier (a pre-router LOCAL_ONLY fast path, present-but-empty by default — no CEE = P40-P45 behavior; a sensitive prompt answered by the CEE never reaches a cloud provider). JVM falsification tests run in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-claim-hybrid-validation-smoke",
        action="store_true",
        help="Run the P47 Android claim-level hybrid validation gate (thread P19G: the P10 upgrade). Source-level gate over engine/HybridSynthesizer: whole-text comparison upgraded to CLAIM-LEVEL verification — splitClaims (deterministic sentence decomposition) + matches (exact/containment + strict 90%% token-overlap for reworded multi-token claims, no fuzzy guessing), per-claim provenance (ClaimVerification on HybridSynthesis), a new CONTRADICTION_PARTIAL state that quarantines (needsRecheck) and names every disputed claim with its source, and the P10 'never silently choose' invariant preserved byte-for-byte on the single-claim path + the chat bridge quarantines CONTRADICTION_PARTIAL. JVM falsification tests run in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-adversarial-suite-smoke",
        action="store_true",
        help="Run the P48 Android instrumentation adversarial suite gate (thread P19H: starts in D). Source-level gate over the real-device proof half: androidTest AdversarialControllerInstrumentedTest (rapid-fire serialization under the heavyweight admission — exactly one local generation in flight, the rest REJECTED, no stale session; stop→CANCELLED on device; the LOCAL_ONLY sensitive prompt never reaches the cloud, CEE-answered or controlled) + CredentialAtRestInstrumentedTest (token round-trip through the REAL Android Keystore, plaintext absent from the secrets file / DataStore / files dir, fresh IV per envelope, GCM tamper detection) + RealGgufInferenceInstrumentedTest @Ignore'd by default (no model in CI; run explicitly with lolaModelPath) + .github/workflows/android-apk.yml building/uploading the androidTest APK and the connected-check job am-instrumenting both suites. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-chat-attachments-smoke",
        action="store_true",
        help="Run the chat-attachments + offline-document-reading gate. Source-level gate over the answer to 'how does the offline AI read/OCR documents from the import folder': cloud/CloudProviderPresets (Minda team endpoint first, then OpenAI/ChatGPT and Groq as one-tap PREFILLS — Save stays explicit, the OpenAI literals live in the presets file not the settings screen) + chat/DocumentReader (sealed Text/OcrNeeded/Unreadable result, format dispatch, on-device pdfbox-android PDF text-layer seam, imports-folder copy, prompt composition truncated to a 12k-char context budget with an explicit ellipsis marker — scanned PDFs and images honestly report OcrNeeded as the next slice, they never crash) + LolaLiveChatScreen (the attach button -> SAF OpenDocument picker -> off-device read on pick -> chip + status -> submitted into the prompt, cleared after send) + the pdfbox-android gradle dependency. JVM falsification tests (DocumentReaderTest) run in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-document-ocr-smoke",
        action="store_true",
        help="Run the on-device OCR for scanned documents gate. Source-level gate over the 'how does the offline AI READ SCANNED documents' slice (continuation of #221): chat/DocumentOcr (the DocumentOcr seam — read(File) + read(Bitmap) — and the PdfPageRenderer seam, plus the on-device implementations AndroidMlKitDocumentOcr [Google ML Kit text recognition, the BUNDLED no-Play-services variant so the OCR model ships in the APK assets = fully offline] and AndroidPdfPageRenderer [pdfbox PDFRenderer.renderImage]) + chat/DocumentReader (OfflineDocumentReader gains the optional ocr + pdfRenderer seams; scanned images and scanned-PDF pages now route through on-device OCR; the honest OcrNeeded reasons — image_ocr_not_yet_built / pdf_ocr_renderer_unavailable / ocr_no_text_found — are preserved when no engine is supplied so #221's behaviour is unchanged; a scanned PDF accumulates page text up to the 12k context budget) + LolaLiveChatScreen (the reader is constructed with the on-device OCR engine) + the com.google.mlkit:text-recognition gradle dependency. JVM falsification tests (DocumentOcrTest) run in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-chat-history-smoke",
        action="store_true",
        help="Run the chat-history + UI-recheck gate. Source-level gate over the fix for 'recheck all button and function, the ui is different from previous': a persisted, resumable conversation (chat/ChatHistory StoredTurn + DataStore ChatHistoryStore — LOCAL_ONLY, never a token) wired into chat/LolaChatBridge (recordTurn accumulates + persists; resume restores on relaunch; newChat clears log + store), a conversation-bubble chat screen (chat/ConversationView Q&A pairs, honest STOPPED/ERROR turns, agent provenance, functional follow-up chips that prefill the composer instead of dead no-op buttons), ALWAYS-visible attach status (the old screen hid failures that never created a chip), A-/A+ font scaling, and the provider settings 'Configured providers' list (see/Load/Delete — before, only the form's id could be removed), SURFACE INDEPENDENCE (chat/work_chat/assistant/bubble each own a chat.turns.<surface> history, bridge stamps every turn), MULTI-AGENT (10 professional AgentCapability types, AgentProfileStore MAX_AGENTS=10 with honest NameTaken/AtCapacity, pure agentPersonaPrompt, persona at submit in both bridge paths, per-answer agent label) and OFFLINE MODEL DOWNLOAD (curated https ModelCatalog, ModelTransport seam, P45-cancellable downloader, ModelDialog with live progress + Cancel). JVM tests (ChatHistoryTest, LolaChatBridgeHistoryTest) run in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-chatgpt-api-smoke",
        action="store_true",
        help="Run the ChatGPT-API (primary cloud) gate. Source-level gate for Anam's 'please add chatgpt api': the OpenAI/ChatGPT preset + transport already existed, but a saved key was decorative while a GGUF was loaded (AUTO is local-first) and provider order was alphabetical DataStore key order. Adds: a CLOUD routing mode (explicit cloud-first, honest marked local fallback, typed no-provider error, no privacy gate — the choice IS the consent), explicit ProviderConfig.priority (lower = first, default 100, tie-broken by id) with priority-ordered enabledConfigs(), preset priorities (team=1, openai=2, groq=3), a settings Priority field + 'p<n>' on configured rows, and a scrollable preset row. JVM tests (IntelligenceRouterTest cloud*, ProviderConfigRepositoryTest priority_*) run in the Android APK job. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-aigentic-ui-smoke",
        action="store_true",
        help="Run the LOLA Aigentic UI gate. Source-level gate for Anam's 'use lola aigentic ui and combine in lola' + screenshot fixes: the old WebView app's dark-navy identity (commit 1b640d8, index.html palette) is now the NATIVE app's Material3 theme applied app-wide in MainActivity (LolaAigenticTheme); edge-to-edge window + statusBarsPadding() so content never overlaps the notification/status header; and the agent SELECTOR (pill chips from the persisted roster, 'no agent' = plain prompt) sits above the chat composer, wired to bridge.selectedAgent. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-v2-shell-smoke",
        action="store_true",
        help="Run the v2 shell + Works folder-import gate. Source-level gate for Anam's 'use lola aigentic ui (the LAYOUT)' + 'how to import any document in folder' + 'how to work offline/online': the old WebView app's fixed bottom nav (Chat/Works/Models/Plugins/Settings) is restored natively as the default screen; Works imports a SAF folder and reads every supported document off-device (PDF + on-device OCR + images + office); the corpus feeds the chat so a question answers about the imported folder (no corpus => byte-identical prompt). Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--android-offline-deepdive-smoke",
        action="store_true",
        help="Run the offline deep-dive gate. Source-level gate for Anam's 'offline still rubbish': (1) the CMake path bug that made every shipped liblola_llama.so a STUB (llama.cpp looked for at <repo>/third_party but provisioned at <repo>/android/third_party) — both paths now accepted + the APK reports its runtime state so a stub build WARNS instead of silently failing; (2) the 401 ggml-org catalog URLs dropped for a byte-verified allow-list; (3) the sampler repeat penalty + raised 4096-ctx/512-token budgets (128 cut thinking models mid-answer); (4) the model's chat template applied to (system, prompt) for instruct models. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--gguf-competition-smoke",
        action="store_true",
        help="Run the P18 controlled GGUF competition gate (thread S9/S10): LCF/CEE vs the real tiny-GGUF (qwen2 0.5B). Measured where real (GGUF disk/RAM/cold-start/params from the actual file via lola_gguf; LCF capability from the proven decisive experiment, 0 neural calls, false-solved 0; LCF disk = the real P16 .lcf bytes), estimated where inference needs the Android engine (GGUF free-language — tagged 'estimated', never a fake number). Per-class scores for factual/procedural/technical_reasoning/transfer/free_language; NO overall IQ score; ownership() decides per class and emits the router policy. Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--lcf-file-smoke",
        action="store_true",
        help="Run the P16 binary .lcf gate (thread S8): the durable, versioned, SEGMENTED, memory-mappable cognitive container. It wraps P12's LCPK packed-graph + LBCO bytecode into one file with independent per-segment integrity (header CRC + per-section CRC: corrupt any byte -> LCFError, never a wrong answer). Headline proof: compile the power domain -> write .lcf -> read it back -> the graph segment reconstructs the skill's discriminative content losslessly AND the bytecode segment, EXECUTED BY THE P15 VM, reproduces run_skill's verdicts on every power structural/counterexample problem. open_lcf() mmaps the file and hands out payloads by absolute offset (don't load the whole .lcf). Deterministic, stdlib-only, zero model calls.",
    )
    p.add_argument(
        "--cognitive-vm-smoke",
        action="store_true",
        help="Run the P15 cognitive VM gate (thread sections 36 + 37): a strict, sandboxed interpreter for LBCO bytecode that executes the ACTUAL BYTES. v1 = P12 skill bytecode (CHECK/DIAGNOSE/RECOVER/HALT) — it must reproduce P14's verified verdicts (STOP / FAIL / ACTIVATION_NOT_MET) on all 20 decisive-experiment problems, because section 37's order is 'prove semantic correctness before runtime optimization'. v2 = the section-36 causal instruction set (LOAD_GOAL, FETCH_CAUSES, MATCH_STATE, ASSERT_EVIDENCE, CREATE_HYPOTHESIS, FALSIFY, BRANCH_UNKNOWN, EMIT_GAP, CALL_SKILL, RETURN) — a deterministic causal tournament that verifies one hypothesis or honestly says UNKNOWN (never invents). CALL_SKILL composes nested programs under a recursion + instruction-budget sandbox; the byte decoder is strict (bad magic/version/op/truncation/trailing -> error, never a wrong answer). Deterministic, zero model calls.",
    )
    p.add_argument(
        "--cognitive-skill-smoke",
        action="store_true",
        help="Run the P14 cognitive skill compiler gate (thread section 25 'P14', sections 9-12 + 34 + 35): compile P10's CandidateSkill into the full section-9 CognitiveSkill object (activation_conditions, required_inputs, preconditions, operators, decision_points, evidence_requirements, termination/failure conditions, recovery, exceptions, maturity, version, provenance), expose a section-35 STEP program (PRECONDITION/STEP/STOP/FAIL), run it deterministically and fail-closed (STOP / FAIL-on-insufficient-evidence / ACTIVATION_NOT_MET), walk the section-10 maturity ladder (CANDIDATE..MATURE, demote on regression), fork instead of corrupt (section 11), compose skill networks (section 12), and compile to section-35 -> P12 cognitive bytecode. Builds on P10 + P12; zero model calls.",
    )
    p.add_argument(
        "--live-knowledge-smoke",
        action="store_true",
        help="Run the P13 internet live-knowledge gate (thread S4 'Internet teacher' + section 9 hard boundary): a precise-target retrieval request (section 22) -> source router (preferred class, then trust rank) -> retrieve (caller-provided fetch seam, COUNTED on the P11 internet channel) -> isolate -> claim extraction -> revalidate through the P6 admission gate + epistemic fuse. Trusted source classes (official_doc/research/primary_source) can produce VALIDATED knowledge; weak classes (general_web/ai) produce HYPOTHESSES only; wrong version / stale revision / missing required field / class mismatch -> QUARANTINED; a sealed P11 gate means NO internet at all. The internet never writes directly into LCF — it returns candidate knowledge. Deterministic, zero model calls.",
    )
    p.add_argument(
        "--decisive-experiment",
        action="store_true",
        help="Run the north-star decisive smoke experiment (thread section 24): 20 verified training episodes -> compile local competence -> remove internet/external AI/GGUF (P11 sealed gate) -> 20 unseen problems (5 structural, 5 renamed, 5 topology, 5 counterexample) -> scorecard: solution/causal accuracy, evidence correctness, transfer distance, FALSE-SOLVED rate (must stay extremely low), unknown rate, active nodes, rules executed, RAM, latency, neural calls = 0. Plus P12: the competence survives binary packed-graph LCF and executes identically in cognitive bytecode. Deterministic, zero test-time intelligence calls.",
    )
    p.add_argument(
        "--code-intel",
        help="Index a Python directory with the Code Intelligence layer and print the stats JSON (root path required; DB stored outside the root).",
    )
    p.add_argument(
        "--code-intel-db",
        help="Optional explicit Code Intelligence DB path (default: <root>.codeintel.sqlite next to the root).",
    )
    p.add_argument(
        "--tiny-beast-smoke",
        action="store_true",
        help="Run a synthetic smoke of the Tiny-to-Beast benchmark harness.",
    )
    p.add_argument(
        "--tiny-beast-benchmark",
        help="Evaluate a JSON baseline/learned benchmark pair with fixed-model rules.",
    )
    p.add_argument(
        "--controlled-transfer-benchmark",
        action="store_true",
        help="Run the controlled empirical T2/T3 transfer suite through Lola learning governance.",
    )
    p.add_argument(
        "--historical-replay-scanner-cwd",
        action="store_true",
        help="Replay the provenance-pinned historical scanner CWD path-resolution incident.",
    )
    p.add_argument(
        "--historical-transfer-benchmark",
        action="store_true",
        help="Run the multi-incident historical preflight-validity transfer benchmark.",
    )
    p.add_argument(
        "--prospective-transfer-prereg",
        action="store_true",
        help="Validate the sealed prospective transfer preregistration; this never claims success before holdout reveal.",
    )
    p.add_argument(
        "--prospective-holdout-observe",
        help="Observe one GitHub workflow_run event and emit review-only post-anchor failure evidence; never selects or locks a holdout.",
    )
    p.add_argument(
        "--holdout-observation-output",
        help="Output JSON path for --prospective-holdout-observe. Written only for OBSERVED_REVIEW_REQUIRED.",
    )
    p.add_argument(
        "--prospective-holdout-lock",
        help="Validate the first eligible natural failure and create a pre-repair selection lock using real Git ancestry.",
    )
    p.add_argument(
        "--holdout-lock-output",
        help="Output JSON path for --prospective-holdout-lock. Written only when the candidate is valid.",
    )
    p.add_argument(
        "--prospective-transfer-result",
        help="Validate a Phase-B prospective transfer result using the sealed anchor and real local Git ancestry.",
    )
    p.add_argument(
        "--require-sovereign",
        action="store_true",
        help="Require the learned benchmark trial to use no external AI.",
    )

    # Shared / source-project options
    p.add_argument("--resolve-urls", action="store_true")
    p.add_argument("--live-monitor", action="store_true")
    p.add_argument("--capture-all-code", action="store_true")
    p.add_argument("--copy-public-certs", action="store_true")
    p.add_argument("--no-persist-events", action="store_true")

    # APK options
    p.add_argument("--decompile", action="store_true")
    p.add_argument("--keep-decompiled", action="store_true")
    p.add_argument("--apk-analysis", default="apk-analysis.json")
    p.add_argument("--apk-report", default="apk-report.html")
    p.add_argument("--checks", default="", help="Comma-separated APK target-plan checks from the built-in library.")

    # Shared output behavior
    p.add_argument("--cleanup", action="store_true")
    p.add_argument("--no-open", action="store_true")
    p.add_argument(
        "--handoff-validate",
        help="Validate a local handoff contract v1.0 JSON manifest.",
    )
    p.add_argument(
        "--handoff-run",
        help="Execute a local handoff contract v1.0 JSON manifest.",
    )
    p.add_argument(
        "--handoff-result",
        help="Optional output path for handoff result JSON.",
    )

    return p


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()

    if args.handoff_validate and args.handoff_run:
        parser.error("--handoff-validate and --handoff-run cannot be used together.")
    if args.holdout_observation_output and not args.prospective_holdout_observe:
        parser.error("--holdout-observation-output requires --prospective-holdout-observe.")
    if args.holdout_lock_output and not args.prospective_holdout_lock:
        parser.error("--holdout-lock-output requires --prospective-holdout-lock.")

    special_modes = sum(
        bool(value)
        for value in (
            args.cognitive_smoke,
            args.cognitive_loop_smoke,
            args.tiny_beast_smoke,
            args.tiny_beast_benchmark,
            args.controlled_transfer_benchmark,
            args.historical_replay_scanner_cwd,
            args.historical_transfer_benchmark,
            args.prospective_transfer_prereg,
            args.prospective_holdout_observe,
            args.prospective_holdout_lock,
            args.prospective_transfer_result,
            args.handoff_validate,
            args.handoff_run,
            args.cognitive_loop,
            args.cognitive_entry,
            args.full_chain_smoke,
            args.stack_verify,
        )
    )
    if special_modes > 1:
        parser.error("Choose only one cognitive/benchmark/handoff command at a time.")

    if args.cognitive_smoke:
        if args.target_option or args.target_positional:
            parser.error("--cognitive-smoke must run without target inputs.")
        from lola_sovereign_runtime import run_sovereign_smoke

        result = run_sovereign_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.cognitive_loop_smoke and args.cognitive_loop:
        parser.error("--cognitive-loop-smoke and --cognitive-loop cannot be used together.")
    if args.cognitive_loop_smoke:
        if args.target_option or args.target_positional:
            parser.error("--cognitive-loop-smoke must run without target inputs.")
        from lola_cognitive_loop_smoke import run_cognitive_loop_smoke

        result = run_cognitive_loop_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.cognitive_loop:
        if args.target_option or args.target_positional:
            parser.error("--cognitive-loop must run without target inputs.")
        from lola_cognitive_loop import run_cognitive_loop

        input_doc = json.loads(Path(args.cognitive_loop).read_text(encoding="utf-8"))
        result = run_cognitive_loop(input_doc)
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0

    if args.cognitive_entry:
        if args.target_option or args.target_positional:
            parser.error("--cognitive-entry must run without target inputs.")
        from dataclasses import asdict
        from lola_cognitive_entry import cognitive_entry
        from lola_interaction_gateway import ActorIdentity, TrustClass

        doc = json.loads(Path(args.cognitive_entry).read_text(encoding="utf-8"))
        actor_doc = doc.get("actor") or {}
        actor = ActorIdentity(
            actor_id=str(actor_doc.get("actor_id", "")),
            trust_class=TrustClass(str(actor_doc.get("trust_class", "UNTRUSTED"))),
            granted_scopes=frozenset(actor_doc.get("granted_scopes") or ()),
        )
        # the actors table is the gate's source of truth; when omitted,
        # the single supplied actor is trusted to be known.
        actors = doc.get("actors")
        if actors is None:
            actors = {actor.actor_id: actor}
        else:
            actors = {
                str(aid): ActorIdentity(
                    actor_id=str(aid),
                    trust_class=TrustClass(str(ad.get("trust_class", "UNTRUSTED"))),
                    granted_scopes=frozenset(ad.get("granted_scopes") or ()),
                )
                for aid, ad in actors.items()
            }
        result = cognitive_entry(
            str(doc.get("transport", "")),
            str(doc.get("raw", "")),
            actor,
            session_id=str(doc.get("session_id", "")),
            actors=actors,
            capability=str(doc.get("capability", "cognitive_query")),
            verified_state=doc.get("verified_state") or {},
            inspectable=tuple(doc.get("inspectable") or ()),
            inventory=doc.get("inventory"),
            frozen_idea=doc.get("frozen_idea"),
            external_hits=tuple(doc.get("external_hits") or ()),
            prediction=doc.get("prediction"),
            observed=doc.get("observed"),
        )
        print(json.dumps(asdict(result), indent=2, ensure_ascii=False,
                         sort_keys=True))
        return 0

    if args.full_chain_smoke:
        if args.target_option or args.target_positional:
            parser.error("--full-chain-smoke must run without target inputs.")
        from lola_full_chain_smoke import run_full_chain_smoke

        result = run_full_chain_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.stack_verify:
        if args.target_option or args.target_positional:
            parser.error("--stack-verify must run without target inputs.")
        from lola_stack_verify import verify_merged_stack

        result = verify_merged_stack()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.code_intel_smoke:
        if args.target_option or args.target_positional:
            parser.error("--code-intel-smoke must run without target inputs.")
        from lola_code_intel import run_code_intel_smoke

        result = run_code_intel_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.candidate_smoke:
        if args.target_option or args.target_positional:
            parser.error("--candidate-smoke must run without target inputs.")
        from lola_candidate import run_candidate_smoke

        result = run_candidate_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.causal_graph_smoke:
        if args.target_option or args.target_positional:
            parser.error("--causal-graph-smoke must run without target inputs.")
        from lola_causal_codegraph import run_causal_codegraph_smoke

        result = run_causal_codegraph_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.concurrent_learning_smoke:
        if args.target_option or args.target_positional:
            parser.error("--concurrent-learning-smoke must run without target inputs.")
        from lola_concurrent_learning import run_concurrent_learning_smoke

        result = run_concurrent_learning_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.lks_smoke:
        if args.target_option or args.target_positional:
            parser.error("--lks-smoke must run without target inputs.")
        from lola_lks import run_lks_smoke

        result = run_lks_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.model_tiers_smoke:
        if args.target_option or args.target_positional:
            parser.error("--model-tiers-smoke must run without target inputs.")
        from lola_model_tiers import run_model_tiers_smoke

        result = run_model_tiers_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.gguf_smoke:
        if args.target_option or args.target_positional:
            parser.error("--gguf-smoke must run without target inputs.")
        from lola_gguf import run_gguf_smoke

        result = run_gguf_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.envelope_smoke:
        if args.target_option or args.target_positional:
            parser.error("--envelope-smoke must run without target inputs.")
        from lola_capability_envelope import run_envelope_smoke

        result = run_envelope_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.preferences_smoke:
        if args.target_option or args.target_positional:
            parser.error("--preferences-smoke must run without target inputs.")
        from lola_preferences import run_preferences_smoke

        result = run_preferences_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.lcf_cee_smoke:
        if args.target_option or args.target_positional:
            parser.error("--lcf-cee-smoke must run without target inputs.")
        from lola_lcf_cee_smoke import run_lcf_cee_smoke

        result = run_lcf_cee_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.structural_transfer_smoke:
        if args.target_option or args.target_positional:
            parser.error("--structural-transfer-smoke must run without target inputs.")
        from lola_structural_transfer import run_structural_transfer_smoke

        result = run_structural_transfer_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.immunity_smoke:
        if args.target_option or args.target_positional:
            parser.error("--immunity-smoke must run without target inputs.")
        from lola_immunity_admission import run_immunity_smoke

        result = run_immunity_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.adaptive_execution_smoke:
        if args.target_option or args.target_positional:
            parser.error("--adaptive-execution-smoke must run without target inputs.")
        from lola_adaptive_execution import run_adaptive_smoke

        result = run_adaptive_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_runtime_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-runtime-smoke must run without target inputs.")
        from lola_android_runtime import run_android_runtime_smoke

        result = run_android_runtime_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_runtime_controller_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-runtime-controller-smoke must run without target inputs.")
        from lola_android_runtime_controller import run_android_runtime_controller_smoke

        result = run_android_runtime_controller_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_credentials_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-credentials-smoke must run without target inputs.")
        from lola_android_credentials import run_android_credentials_smoke

        result = run_android_credentials_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_provider_factory_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-provider-factory-smoke must run without target inputs.")
        from lola_android_provider_factory import run_android_provider_factory_smoke

        result = run_android_provider_factory_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_minda_defaults_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-minda-defaults-smoke must run without target inputs.")
        from lola_android_minda_defaults import run_android_minda_defaults_smoke

        result = run_android_minda_defaults_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_multi_turn_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-multi-turn-smoke must run without target inputs.")
        from lola_android_multi_turn import run_android_multi_turn_smoke

        result = run_android_multi_turn_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_tool_calls_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-tool-calls-smoke must run without target inputs.")
        from lola_android_tool_calls import run_android_tool_calls_smoke

        result = run_android_tool_calls_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_tool_agent_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-tool-agent-smoke must run without target inputs.")
        from lola_android_tool_agent import run_android_tool_agent_smoke

        result = run_android_tool_agent_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_brain_tool_agent_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-brain-tool-agent-smoke must run without target inputs.")
        from lola_android_brain_tool_agent import run_android_brain_tool_agent_smoke

        result = run_android_brain_tool_agent_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_agent_ui_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-agent-ui-smoke must run without target inputs.")
        from lola_android_agent_ui import run_android_agent_ui_smoke

        result = run_android_agent_ui_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_provider_state_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-provider-state-smoke must run without target inputs.")
        from lola_android_provider_state import run_android_provider_state_smoke

        result = run_android_provider_state_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.privacy_classifier_smoke:
        if args.target_option or args.target_positional:
            parser.error("--privacy-classifier-smoke must run without target inputs.")
        from lola_android_privacy_classifier import run_android_privacy_classifier_smoke

        result = run_android_privacy_classifier_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_lifecycle_cancellation_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-lifecycle-cancellation-smoke must run without target inputs.")
        from lola_android_lifecycle_cancellation import run_android_lifecycle_cancellation_smoke

        result = run_android_lifecycle_cancellation_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_cee_integration_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-cee-integration-smoke must run without target inputs.")
        from lola_android_cee_integration import run_android_cee_integration_smoke

        result = run_android_cee_integration_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_claim_hybrid_validation_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-claim-hybrid-validation-smoke must run without target inputs.")
        from lola_android_claim_hybrid_validation import run_android_claim_hybrid_validation_smoke

        result = run_android_claim_hybrid_validation_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_adversarial_suite_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-adversarial-suite-smoke must run without target inputs.")
        from lola_android_adversarial_suite import run_android_adversarial_suite_smoke

        result = run_android_adversarial_suite_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_chat_attachments_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-chat-attachments-smoke must run without target inputs.")
        from lola_android_chat_attachments import run_android_chat_attachments_smoke

        result = run_android_chat_attachments_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_document_ocr_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-document-ocr-smoke must run without target inputs.")
        from lola_android_document_ocr import run_android_document_ocr_smoke

        result = run_android_document_ocr_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_chat_history_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-chat-history-smoke must run without target inputs.")
        from lola_android_chat_history import run_android_chat_history_smoke

        result = run_android_chat_history_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_chatgpt_api_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-chatgpt-api-smoke must run without target inputs.")
        from lola_android_chatgpt_api import run_android_chatgpt_api_smoke

        result = run_android_chatgpt_api_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_aigentic_ui_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-aigentic-ui-smoke must run without target inputs.")
        from lola_android_aigentic_ui import run_android_aigentic_ui_smoke

        result = run_android_aigentic_ui_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_v2_shell_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-v2-shell-smoke must run without target inputs.")
        from lola_android_v2_shell import run_android_v2_shell_smoke

        result = run_android_v2_shell_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.android_offline_deepdive_smoke:
        if args.target_option or args.target_positional:
            parser.error("--android-offline-deepdive-smoke must run without target inputs.")
        from lola_android_offline_deepdive import run_android_offline_deepdive_smoke

        result = run_android_offline_deepdive_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.gguf_competition_smoke:
        if args.target_option or args.target_positional:
            parser.error("--gguf-competition-smoke must run without target inputs.")
        from lola_gguf_competition import run_gguf_competition_smoke

        result = run_gguf_competition_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.lcf_file_smoke:
        if args.target_option or args.target_positional:
            parser.error("--lcf-file-smoke must run without target inputs.")
        from lola_lcf_file import run_lcf_file_smoke

        result = run_lcf_file_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.cognitive_vm_smoke:
        if args.target_option or args.target_positional:
            parser.error("--cognitive-vm-smoke must run without target inputs.")
        from lola_cognitive_vm import run_cognitive_vm_smoke

        result = run_cognitive_vm_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.cognitive_skill_smoke:
        if args.target_option or args.target_positional:
            parser.error("--cognitive-skill-smoke must run without target inputs.")
        from lola_cognitive_skill import run_cognitive_skill_smoke

        result = run_cognitive_skill_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.live_knowledge_smoke:
        if args.target_option or args.target_positional:
            parser.error("--live-knowledge-smoke must run without target inputs.")
        from lola_live_knowledge import run_live_knowledge_smoke

        result = run_live_knowledge_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.mobile_opt_smoke:
        if args.target_option or args.target_positional:
            parser.error("--mobile-opt-smoke must run without target inputs.")
        from lola_mobile_opt import run_mobile_opt_smoke

        result = run_mobile_opt_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.decisive_experiment:
        if args.target_option or args.target_positional:
            parser.error("--decisive-experiment must run without target inputs.")
        from lola_decisive_experiment import run_decisive_smoke

        result = run_decisive_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.learn_once_smoke:
        if args.target_option or args.target_positional:
            parser.error("--learn-once-smoke must run without target inputs.")
        from lola_learn_once import run_learn_once_smoke

        result = run_learn_once_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.knowledge_compiler_smoke:
        if args.target_option or args.target_positional:
            parser.error("--knowledge-compiler-smoke must run without target inputs.")
        from lola_knowledge_compiler import run_knowledge_compiler_smoke

        result = run_knowledge_compiler_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.neural_fallback_smoke:
        if args.target_option or args.target_positional:
            parser.error("--neural-fallback-smoke must run without target inputs.")
        from lola_tiny_encoder import run_tiny_encoder_smoke
        from lola_neural_fallback import run_neural_fallback_smoke

        enc = run_tiny_encoder_smoke()
        fb = run_neural_fallback_smoke()
        result = {
            "passed": bool(enc["passed"]) and bool(fb["passed"]),
            "tiny_encoder": enc,
            "neural_fallback": fb,
        }
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.trusted_edge_smoke:
        if args.target_option or args.target_positional:
            parser.error("--trusted-edge-smoke must run without target inputs.")
        from lola_trusted_edge import run_trusted_edge_smoke

        result = run_trusted_edge_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.code_intel:
        if args.target_positional:
            parser.error("--code-intel takes its root as the option value, not a positional.")
        from dataclasses import asdict
        from lola_code_intel import CodeIndex

        root = Path(args.code_intel)
        db = Path(args.code_intel_db) if args.code_intel_db else None
        idx = CodeIndex(root, db_path=db)
        try:
            stats = idx.index()
        finally:
            idx.close()
        print(json.dumps(asdict(stats), indent=2, ensure_ascii=False, sort_keys=True))
        return 0

    if args.tiny_beast_smoke:
        if args.target_option or args.target_positional:
            parser.error("--tiny-beast-smoke must run without target inputs.")
        from lola_tiny_beast_benchmark import run_tiny_beast_smoke

        result = run_tiny_beast_smoke()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("passed") else 1

    if args.tiny_beast_benchmark:
        if args.target_option or args.target_positional:
            parser.error("--tiny-beast-benchmark must run without target inputs.")
        from lola_tiny_beast_benchmark import evaluate_growth, load_benchmark_pair

        baseline, learned = load_benchmark_pair(Path(args.tiny_beast_benchmark))
        result = evaluate_growth(
            baseline,
            learned,
            require_sovereign=bool(args.require_sovereign),
        )
        payload = result.as_dict()
        payload["empirical_beast_claim"] = bool(result.passed)
        print(json.dumps(payload, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.passed else 2

    if args.controlled_transfer_benchmark:
        if args.target_option or args.target_positional:
            parser.error("--controlled-transfer-benchmark must run without target inputs.")
        from lola_controlled_transfer_benchmark import run_controlled_transfer_suite

        result = run_controlled_transfer_suite()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("controlled_empirical_claim") else 2

    if args.historical_replay_scanner_cwd:
        if args.target_option or args.target_positional:
            parser.error("--historical-replay-scanner-cwd must run without target inputs.")
        from lola_historical_replay import run_scanner_cwd_historical_replay

        result = run_scanner_cwd_historical_replay()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("historical_replay_claim") else 2

    if args.historical_transfer_benchmark:
        if args.target_option or args.target_positional:
            parser.error("--historical-transfer-benchmark must run without target inputs.")
        from lola_historical_transfer import run_historical_transfer_suite

        result = run_historical_transfer_suite()
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("historical_transfer_claim") else 2

    if args.prospective_transfer_prereg:
        if args.target_option or args.target_positional:
            parser.error("--prospective-transfer-prereg must run without target inputs.")
        from lola_prospective_prereg import load_preregistration, validate_preregistration

        result = validate_preregistration(load_preregistration())
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("valid") else 2

    if args.prospective_holdout_observe:
        if args.target_option or args.target_positional:
            parser.error("--prospective-holdout-observe must run without target inputs.")
        if not args.holdout_observation_output:
            parser.error("--prospective-holdout-observe requires --holdout-observation-output.")
        from lola_prospective_holdout_observer import observe_workflow_event

        event_path = Path(args.prospective_holdout_observe)
        event = json.loads(event_path.read_text(encoding="utf-8"))
        result = observe_workflow_event(event, repository_root=ROOT)
        if result.get("observation_created"):
            output_path = Path(args.holdout_observation_output).expanduser().resolve()
            output_path.parent.mkdir(parents=True, exist_ok=True)
            output_path.write_text(
                json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True) + "\n",
                encoding="utf-8",
            )
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0

    if args.prospective_holdout_lock:
        if args.target_option or args.target_positional:
            parser.error("--prospective-holdout-lock must run without target inputs.")
        if not args.holdout_lock_output:
            parser.error("--prospective-holdout-lock requires --holdout-lock-output.")
        from lola_prospective_holdout import build_selection_lock, validate_holdout_candidate

        candidate_path = Path(args.prospective_holdout_lock)
        candidate = json.loads(candidate_path.read_text(encoding="utf-8"))
        if not isinstance(candidate, dict):
            result = {
                "valid_candidate": False,
                "status": "REJECTED_HOLDOUT_CANDIDATE",
                "reasons": ["candidate_must_be_json_object"],
                "prospective_claim": False,
                "blind_holdout_claim": False,
                "production_world_claim": False,
            }
            print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
            return 2

        verdict = validate_holdout_candidate(candidate, repository_root=ROOT)
        if not verdict.get("valid_candidate"):
            print(json.dumps(verdict, indent=2, ensure_ascii=False, sort_keys=True))
            return 2

        lock = build_selection_lock(candidate, repository_root=ROOT)
        output_path = Path(args.holdout_lock_output).expanduser().resolve()
        output_path.parent.mkdir(parents=True, exist_ok=True)
        output_path.write_text(
            json.dumps(lock, indent=2, ensure_ascii=False, sort_keys=True) + "\n",
            encoding="utf-8",
        )
        print(json.dumps(lock, indent=2, ensure_ascii=False, sort_keys=True))
        return 0

    if args.prospective_transfer_result:
        if args.target_option or args.target_positional:
            parser.error("--prospective-transfer-result must run without target inputs.")
        from lola_prospective_result import load_prospective_result, evaluate_prospective_result

        result = evaluate_prospective_result(
            load_prospective_result(Path(args.prospective_transfer_result)),
            repository_root=ROOT,
        )
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return 0 if result.get("prospective_claim") else 2

    if args.handoff_validate or args.handoff_run:
        if args.target_option or args.target_positional:
            parser.error(
                "Handoff commands cannot be combined with --target or positional targets."
            )
        from lola_handoff_adapter import (
            execute_handoff_manifest,
            handoff_exit_code,
            validate_handoff_manifest,
        )

        if args.handoff_validate:
            payload, code = validate_handoff_manifest(Path(args.handoff_validate))
            print(json.dumps(payload, indent=2, ensure_ascii=False, sort_keys=True))
            return code

        result = execute_handoff_manifest(
            Path(args.handoff_run),
            Path(args.handoff_result).resolve() if args.handoff_result else None,
        )
        print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
        return handoff_exit_code(result)

    raw_target = args.target_option or args.target_positional
    if not raw_target:
        parser.error(
            "No target supplied. Example: python lola.py --target C:\\Apps\\sample.apk"
        )

    target = Path(raw_target).expanduser().resolve()
    if not target.exists():
        parser.error(f"Target does not exist: {target}")

    is_apk = target.is_file() and target.suffix.lower() == ".apk"

    print("TARGET      :", target)
    print("TYPE        :", "APK" if is_apk else ("DIRECTORY" if target.is_dir() else "FILE"))

    if is_apk:
        return run_apk(args, target)

    return run_project(args, target)


if __name__ == "__main__":
    raise SystemExit(main())