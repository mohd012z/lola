# LOLA local-first hybrid AI — engineering blueprint
Revision: 2026-10-30 | Status: DESIGN + source-reviewed fixes; NOT an APK release
Branch: `fix/pr230-chatrunner-concurrency-20261029` | PR #230: preserve OPEN/DRAFT, do not merge or enable paid Actions/API.

## 1. Decision record
**ADR-001** Keep current Kotlin Android/WebView UI, Gradle 8.7, AGP 8.5.2, Kotlin 1.9.24, compile/target SDK 34. No Compose migration until Android regression gates pass.
**ADR-002** One process-scoped request coordinator owns admission, session snapshot, cancellation and history writes. Current processRunLock is a temporary serialization mechanism, not a durable queue or transaction.
**ADR-003** Inference is an interface with explicit local, remote and deterministic-L0 implementations. Importing GGUF does not imply native inference.
**ADR-004** Default to local-only when native engine is ready. Remote egress is opt-in and displayed per provider; a session explicitly bound to provider X cannot fail over to Y.
**ADR-005** No live tool execution from untrusted LLM text without local allowlist, schema validation and explicit approval for sensitive effects.
**ADR-006** No release without real Gradle test output, APK signing/alignment/hash, and authorized-device install/launch evidence.

## 2. Actual baseline and evidence
Reviewed paths: `app/app/src/main/java/com/lola/aigentic/{MainActivity,ChatOverlayService,ChatRunner,PluginLayer,Agent}.kt`; `app/app/src/test/java/com/lola/aigentic/ChatRunnerTest.kt`; `app/build-local-apk.sh`.
The main chat, voice transcript, assistant panel and overlay now delegate to ChatRunner on the repair branch. A fair process-wide ReentrantLock serializes requests across runner instances. Overlay no longer pre-appends the user message. Session-switch/delete guards and provider URL policy are present. These are source-level facts, not proof of Android behavior.
The Kotlin/JVM smoke harness previously reported 7/7 runner and 11/11 transport cases passing, but copied logic with stubs rather than the full Android/JUnit project. Android SDK, Gradle, adb, apksigner and zipalign were unavailable in that execution environment. GitHub Actions diagnostic previously failed before steps; root cause unverified.

## 3. End-to-end flow
```text
WebView/voice/overlay/assistant
 -> RequestCoordinator.submit(ChatRequest{requestId,source,sessionId,providerBinding,mode,body})
 -> atomic admission; immutable session+policy snapshot; bounded queue
 -> redact and classify data; consent gate
 -> RoutePolicy:
      LOCAL_ONLY -> local adapter if loaded; else explicit local-unavailable error
      REMOTE_ONLY -> chosen enabled HTTPS provider
      HYBRID_CONSENTED -> local first; remote only with explicit permission for THIS data category
      BOUND_SESSION -> only bound provider; never cross-route
 -> InferenceAdapter.generate(prompt,token,cancel,stream)
 -> Agent planner (optional) -> validated tool plan -> approval -> executor -> observations
 -> atomic history append (user + assistant + metadata, or explicit failure)
 -> event stream to UI and metrics (no secrets).
```
A user-visible 'busy' rejection must not silently discard text. Return an admission result with reason; either queue bounded requests or leave the draft intact.

## 4. Interfaces (proposed Kotlin contracts; not yet implemented)
```kotlin
enum class RouteMode { LOCAL_ONLY, REMOTE_ONLY, HYBRID_CONSENTED }
data class ChatRequest(
  val id: String, val source: String, val sessionId: String,
  val text: String, val routeMode: RouteMode, val boundProviderId: String?
)
sealed interface Admission {
  data class Accepted(val id: String): Admission
  data class Rejected(val reason: String): Admission
}
interface InferenceAdapter {
  val id: String
  fun health(): AdapterHealth
  suspend fun generate(request: InferenceRequest, emit: (TokenEvent)->Unit): InferenceResult
  suspend fun cancel(requestId: String)
}
interface RoutePolicy {
  fun decide(request: ChatRequest, providers: List<ProviderStatus>, consent: ConsentSnapshot): RouteDecision
}
```
Implementation must use Android lifecycle-safe CoroutineScope/SupervisorJob or equivalent; current blocking HTTP client requires cancellable transport and timeout policy. Persist session changes using a transactional store; a JVM lock cannot protect separate Android processes or process termination.

## 5. Hybrid router truth table
| Mode | Local ready | Remote consent | Explicit binding | Action |
|---|---|---|---|---|
| LOCAL_ONLY | yes | any | none | local |
| LOCAL_ONLY | no | any | none | local unavailable; no cloud |
| REMOTE_ONLY | any | yes | enabled provider | only bound remote |
| REMOTE_ONLY | any | no | any | consent required |
| HYBRID_CONSENTED | yes | any | none | local |
| HYBRID_CONSENTED | no | yes | none | chosen enabled remote with visible egress |
| HYBRID_CONSENTED | no | no | none | ask for consent, never silent fallback |
| any | any | any | disabled/removed provider | explicit binding failure; never reroute |
Do not automatically replay messages after an ambiguous network timeout: the remote server may have processed the request. Avoid retry on 401/403, malformed request, cancellation. Apply bounded retry/backoff only to clearly retry-safe failures, respecting Retry-After and budget.

## 6. Native GGUF implementation (separate gated milestone)
- Evaluate pinned, licensed `llama.cpp` upstream Android JNI/CMake example. Record upstream commit, NDK version, ABI and license notices in dependency lock file.
- Use arm64-v8a first. Load model via SAF import into private storage; verify GGUF header and SHA-256; keep checksum and provenance.
- Memory gate: compare model mapped memory + KV cache + overhead against runtime budget; reject or reduce context on OOM risk. Do not promise a 3B–4B Q4 model will fit every device.
- Initial profile: context 4096, 4 threads, conservative token budget; benchmark warm/cold start, tokens/s, peak RSS, thermal throttling, battery.
- Stream tokens with cancellation, unload on memory pressure, avoid blocking UI, and validate airplane-mode no-egress behavior.
- L0 deterministic fallback remains visibly distinct from real GGUF generation.

## 7. Provider and credential controls
- Reject userinfo/query/fragment in provider base URL, block HTTP public hosts, require HTTPS for bearer credentials, disable HTTP redirects.
- For HTTP local endpoints, enforce explicit user approval; literal private IP allowlist alone is not a guarantee against local-network interception. Prefer HTTPS even on LAN.
- Pin provider base URL normalization (/v1 suffix), handle 200/401/403/429/5xx, malformed JSON, response-size caps, cancellation, and timeouts.
- Replace regex response parsing with a structured JSON parser and robust content validation.
- Move API keys from app-private plaintext into Android Keystore-backed authenticated encryption with migration, backup exclusions and key invalidation recovery.
- Do not log authorization headers, provider response bodies, file contents, prompts or keys.

## 8. UI and state machine
States: IDLE -> QUEUED -> RUNNING_LOCAL/RUNNING_REMOTE -> TOOL_APPROVAL/TOOL_RUNNING -> SUCCEEDED/FAILED/CANCELLED.
Always show route, bound provider, consent, offline status, request duration and error category. Keep input on admission failure. Session deletion, clear, provider binding and switching must be transactional with in-flight requests.
Overlay service must update TextView only on main thread and clean up foreground service lifecycle; instrument background/resume, orientation, permission revoke and overlay stop.

## 9. Data model and migrations
Tables: Session(id, title, workId, providerBinding, createdAt, updatedAt, revision); Message(id, sessionId, role, content, requestId, status, createdAt); Request(id, sessionId, source, route, providerId, status, startedAt, finishedAt); ToolEvent(id, requestId, toolName, approved, resultHash); ProviderHealth(providerId, lastStatus, cooldownUntil); Consent(providerId, scope, grantedAt, revokedAt).
Migrate old file logs once, idempotently; back up before migration; preserve UTF-8 newlines and roles; do not silently reassign orphaned sessions. Consider Room with transactions; migration tests mandatory.

## 10. Threat model and failure injection
- Data exfiltration via remote fallback -> explicit opt-in, provider binding, visible egress.
- Tool prompt injection -> allowlisted executor, schema checks, approval and observation provenance.
- Provider URL SSRF/DNS rebinding -> validate redirects, DNS and local network boundaries at request time; no implicit local file access.
- Credential theft -> Keystore, no logs/backups, TLS.
- Cross-surface concurrency -> single coordinator, atomic DB transactions, immutable session snapshot.
- Interrupted/duplicated requests -> request ID, idempotent history writes, cancellation state, recovery.
- Android lifecycle -> process death/restart, overlay permission revoked, background limits.
- Memory/thermal -> native model load failure, cancellation, bounded context and fallback with consent.
- CI provisioning -> separate runner failure from compile/test failure, collect job steps/logs when available.

## 11. Milestones, gates and dependency order
M0 (source audit): inspect code, manifest, dependencies, actions, existing tests; record precise SHAs.
M1 (build restoration): SDK34/JDK17+, Gradle 8.7 wrapper, testDebugUnitTest, assembleDebug; archive JUnit XML, APK and exact logs. No paid Actions.
M2 (coordinator): implement atomic admission, queue or rejection, session snapshot, cancellation, persistence; add concurrency/race regression tests.
M3 (provider): URL policy, JSON parsing, TLS, redaction, timeout/redirect/429/5xx test server; key migration.
M4 (hybrid policy): explicit local-only/remote-only/hybrid consent, no cross-route for bound sessions, cost ceiling; test every truth-table row.
M5 (local engine): JNI llama.cpp pinned build; real GGUF generation on arm64; model integrity, OOM and offline tests.
M6 (agent): tool permissions, approval, deterministic observations, audit log and adversarial prompt tests.
M7 (APK): apksigner verify, zipalign -c, SHA256, ADB install and launch on authorized device; UI/voice/overlay/assistant regression.
M8 (review): compare repair branch to PR #230, reconcile without merging; release only after evidence.

## 12. Minimum reproducible verification
From the `app` subproject on an Android SDK 34/JDK17+ machine:
```bash
./gradlew :app:testDebugUnitTest --no-daemon --stacktrace
./gradlew :app:assembleDebug --no-daemon --stacktrace
bash build-local-apk.sh
LOLA_VERIFY_INSTALL=1 bash build-local-apk.sh   # only with authorized ADB device
```
Capture: command, UTC timestamp, exact commit, exit code, JUnit XML, Gradle output, SHA256, apksigner result, zipalign result, ADB install/launch smoke. If SDK/tooling absent: mark UNVERIFIED, not PASS.

## 13. Acceptance and release policy
P0 acceptance: no compile errors; all Android unit tests pass; WebView, assistant and overlay each produce one user+one assistant per normal request; no cross-provider leakage; session changes do not corrupt logs; offline mode has zero remote requests; APK signature/alignment/hash and authorized device install verified.
P1 acceptance: robust HTTP edge cases, prompt injection boundaries, cancellation, lifecycle and native GGUF performance.
Ship: HOLD until P0. Keep PR #230 draft/unmerged. Do not enable paid runner minutes, paid provider usage, or change billing.
