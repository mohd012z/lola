# LOLA — Local-first Hybrid Architecture & SOCRATES Review

Status: DESIGN / NOT VERIFIED. Branch: fix/pr230-chatrunner-concurrency-20261029. Keep PR #230 draft and unmerged. No paid Actions or APIs.

## Actual baseline (from source)
- Kotlin Android SDK 34, Java/Kotlin target 17, Gradle wrapper 8.7, WebView UI.
- ChatRunner: shared pipeline; single in-flight request, sessions, provider selection, agent mode.
- ProviderStore: file-backed credentials; ChatClient: blocking HTTP OpenAI-compatible client.
- ProviderRoutingPolicy: session binding is restrictive; disabled or deleted bound provider cannot silently route elsewhere.
- ChatSessions: file-backed session history. Local GGUF inference is NOT present in reviewed runtime.
- Build script: JVM tests -> assembleDebug -> apksigner -> zipalign -> mandatory SHA-256 verification -> optional ADB install.
- GitHub Actions diagnostic previously failed before steps. Do not equate a committed test with a passing test.

## Target architecture (future work, not implemented)
UI (WebView / overlay / assistant) -> single ChatRunner -> request admission -> session snapshot -> policy/consent gate -> router
-> local GGUF (llama.cpp JNI, model checksum, RAM/thermal constraints) OR explicitly enabled remote provider
-> structured response -> allowlisted agent plan -> tool approval / executor -> observations -> persistence -> UI.

Routing requirements:
1. Honor explicit per-session provider binding. No cross-provider fallback for bound sessions.
2. For unbound sessions, prefer available local inference when user selects local-first.
3. Remote fallback requires explicit opt-in, per-provider approval and budget ceiling; never use unknown proxy endpoints.
4. Retry transient failures only with bounded exponential backoff. No retries for 401/403, malformed request or explicit user cancellation.
5. Use circuit breaker and provider health state, but do not silently change data destination.
6. Report L0 deterministic status as L0; never label it as model inference.

Security:
- Migrate plaintext provider key persistence to Android Keystore-backed encryption.
- Validate provider URL scheme and disallow unsafe redirects/credential forwarding; allow local HTTP only with explicit user approval.
- Never log tokens, raw provider error bodies or private document contents.
- Bound tool plan to allowlisted operations; user confirmation for destructive/external actions.
- Redact diagnostics and cap stored response size.

SOCRATES (Socratic design review; not a runtime library):
S — Scope: What task and device constraints are in scope? What is explicitly excluded?
O — Observations: Which claims are evidenced by source, tests, device traces or APK artifacts?
C — Constraints: Which permissions, privacy rules, budgets and session bindings cannot be violated?
R — Risks: What breaks under offline mode, 401, 429, timeouts, OOM, concurrency, revoked credentials?
A — Alternatives: Why choose local GGUF, remote inference, or deterministic L0 for this request?
T — Tests: Which unit, integration, Android, security and installation gates prove the decision?
E — Evidence: Where are the commit SHA, test report, signature, checksum and installation result?
S — Ship: Is release permitted, or must it remain HOLD?

## Execution and acceptance gates
M1: Execute pure JVM tests; report exact passed/failed counts and logs.
M2: Test ChatClient with local mock HTTP server: 200, 401, 429, 500, timeout, malformed response, secrets redaction.
M3: Verify session-bound privacy and agent tool allowlist, cancellation, concurrent requests, persistence.
M4: Implement local inference adapter only after native ABI/model loading design is reviewed; test arm64-v8a device.
M5: Add explicit hybrid routing opt-in, provider health, backoff, privacy/egress audit and cost ceiling.
M6: Run Android SDK 34 Gradle build; verify APK signing, alignment and SHA-256.
M7: Install on authorized Android device and smoke test main chat, overlay, provider disable, offline mode, agent, background transitions.
M8: Reconcile repair branch into PR #230 only after review; keep PR draft and do not merge without approval.

Current release verdict: HOLD. None of M1-M7 is proven complete by a committed patch alone.
