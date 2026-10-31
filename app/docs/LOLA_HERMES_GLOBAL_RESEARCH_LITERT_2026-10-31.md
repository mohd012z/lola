# LOLA — independent global research + Hermes-style specialists + real non-GGUF local LLM

Date: 2026-10-31. Stage: **experimental draft only; not deployed, no executable APK verified.**

## What was implemented

The new Research Hub in `app/app` is independent of model weights and external LLM accounts.

```text
WebView Research Hub (user presses Collect)
  -> MainActivity Research bridge (dedicated worker)
  -> GlobalResearchFeeds (fixed API hosts, HTTPS, no redirects)
  -> ResearchPolicy (canonical URL, dedupe, content and length limits)
  -> ResearchStore (app-private SQLite, max 3,000 records)
  -> ResearchSpecialists (7 local deterministic roles)
  -> Offline cached search + cited original links
```

There is **no automatic crawling** after install, no scheduling, no dynamic shell commands, and no forwarding research metadata to an enabled LLM provider without an additional explicit integration. A user must press Collect to initiate a network fetch. Retrieved headlines and publisher metadata are untrusted DATA; agent roles cannot convert them into instructions.

## Public source registry (no accounts needed for small-scale public requests)

| Source | Host | Primary use | Implemented operation | Caveat |
|---|---|---|---|---|
| GDELT DOC 2.0 | `api.gdeltproject.org` | Multilingual global news coverage | `/api/v2/doc/doc?query=...&mode=artlist&maxrecords=12&format=json&timespan=7d` | News aggregation, **not verified facts**, API can rate-limit or vary its response |
| Crossref | `api.crossref.org` | DOI, publisher, article metadata | `/works?rows=12&query.bibliographic=...` | Store metadata only; publisher abstracts may be copyrighted |
| OpenAlex | `api.openalex.org` | Research works and scholarly discovery | `/works?per_page=12&search=...` | Small keyless access; free API key for higher daily budget; do not auto-upgrade into paid usage |
| Hacker News | `hacker-news.firebaseio.com` | Technology discussions and industry signals | `/v0/topstories.json` plus up to 12 item reads | Has **no keyword search endpoint**; only filters currently top-ranked titles, and can return zero matches |

Official references:
- https://blog.gdeltproject.org/gdelt-doc-2-0-api-debuts/
- https://www.crossref.org/documentation/retrieve-metadata/rest-api/
- https://help.openalex.org/api/authentication/
- https://github.com/HackerNews/API

**Evidence boundary:** The public HN topstories endpoint was externally accessible in the research session. The search/browse environment could not directly open GDELT, Crossref or OpenAlex JSON endpoints; their client implementations follow published API documentation and remain **unverified against live server responses**. Fetch exceptions and rate limits are isolated by source and displayed in the UI. All code requires internet to refresh; cached SQLite records remain readable offline.

The core never stores full articles and does not generate fabricated summaries. It persists source ID, title, normalized source URL, limited metadata snippet, category, timestamps and a stable 128-bit-prefix SHA-256 ID. SQLite retains at most 3,000 current records; search accepts up to six query terms, binds SQL parameters and sorts cached records by fetch time.

## Seven specialist stages — inspired by Hermes, not a clone

| Specialist | Scope / permission | Exact output |
|---|---|---|
| Scout / Discover | Fixed four public APIs on explicit request | Source metadata and per-source failures |
| Deduplicator | Local metadata only | Canonical-URL deduplication |
| Validator | Local URL/title checks | Candidate records; does **not** prove article truth |
| Relevance Analyst | Local strings only | Keyword relevance order; no LLM |
| Corroboration Reviewer | Local publisher domains | Single vs multiple domain warning, no agreement assumption |
| Archivist | App-private research DB | Cached records; no remote writes |
| Citation Writer | Indexed source metadata | URLs and evidence cards; no generated claims |

The implementation deliberately does not import Hermes' Python terminal execution, web-browser command tools, or autonomous unreviewed code actions into Android. It adapts the **architectural patterns** of specialized roles, memory, tool allowlists and bounded handoffs. Actual Hermes Agent remains a separate open-source project:
- https://github.com/NousResearch/hermes-agent
- https://hermes-agent.nousresearch.com/docs/user-guide/features/delegation
- https://hermes-agent.nousresearch.com/docs/user-guide/features/skills

**Phone warning:** Hermes' own Termux documentation currently states its aarch64 APT package is broken while a fix is in progress; do **not** represent direct Hermes-on-Termux installation as a working requirement.
https://hermes-agent.nousresearch.com/docs/getting-started/termux

## Real on-device AI generation without GGUF

A separate standalone pilot is included at:

```text
app/experimental/litertlm-pilot/
```

It uses the official `com.google.ai.edge.litertlm:litertlm-android:0.18.0` engine, Kotlin 2.4.21, Gradle 8.7 / AGP 8.5.2, and a vetted Apache-2.0 Qwen3-0.6B `.litertlm` model (about 614 MB). The pilot's Kotlin source calls `Engine.initialize()`, `createConversation()` and `sendMessage()` on a serial executor; this is genuine local generation logic, not a fake deterministic replacement. It also imports a selected model through Android's standard document picker and verifies its official SHA-256 before activation.

- Google official documentation: https://developers.google.com/edge/litert-lm/android
- Model: https://huggingface.co/litert-community/Qwen3-0.6B
- Kotlin/Gradle compatibility: https://kotlinlang.org/docs/gradle-configure-project.html

**Crucial status:** The pilot's Gradle build, native runtime dependencies, actual model download, hash verification, generation, phone memory/temperature, signature and device install have **not** been executed in this environment. It is a complete experimental source project, not a working APK claim. It does **not** yet replace the main Aigentic ChatRunner. Consult `app/experimental/litertlm-pilot/README.md` for explicit device gates.

## Executed verification

- Actual compiled Kotlin `ResearchCore.kt`, `ResearchFeeds.kt`, and the checked-in 23-case standalone `ResearchCoreSmoke.kt`: **23/23 PASS** (no network).
- `ResearchStore.kt` compiled under Kotlin 1.9 against lightweight Android API *stubs*. This verifies syntax/type structure only; it is NOT an Android SQLite test.
- Real Aigentic UI JavaScript syntax parse: **PASS**.
- Six fake WebView Research Hub DOM/render tests: **6/6 PASS**, including hostile title text rendered inert via `textContent`.
- Source integration invariants after initial commit: **17/17 PASS**.
- Actual Gradle `:app:testDebugUnitTest`, `:app:assembleDebug`, standalone LiteRT pilot `assembleDebug`, APK verification and device install: **UNVERIFIED**.

To run the pure Kotlin test locally from the `app/` root (requires JDK + `kotlinc`):

```bash
kotlinc app/src/main/java/com/lola/aigentic/ResearchCore.kt \
  app/src/main/java/com/lola/aigentic/ResearchFeeds.kt \
  tests/ResearchCoreSmoke.kt -include-runtime -d /tmp/lola-research-smoke.jar
java -jar /tmp/lola-research-smoke.jar
```

No private tokens, paid AI requests, paid runner minutes or GGUF models were used. A user-triggered source fetch is **not** equivalent to autonomous 24/7 crawling.

## Citation-grounded LLM integration seam (manual, no auto-upload)

The Research Hub now includes a fourth user action: **Copy cited AI prompt**. This uses `ResearchGrounding.prompt` to build a maximum-6,500-character prompt from up to eight relevant indexed references. Each reference has an [R#] ID and original HTTPS source URL. It explicitly treats retrieved metadata as untrusted and instructs a later model not to invent unsupported claims.

`MainActivity.researchPromptJson` returns the prompt to the WebView, whose button copies it to the local clipboard through LOLA's existing `copyText` bridge. It **does not** silently send research context to a cloud provider or the experimental LiteRT engine. The user can review/paste this cited prompt into a deliberately enabled AI chat later.

- Pure Kotlin research smoke: **23/23** executed and passed after recompilation.
- Bounded prompt composition: **4/4** additional standalone Kotlin smoke checks passed (source ID, eight-reference limit, size and injection warning).
- Android ResearchStore compiled against API stubs; **actual Android SQLite execution remains unverified**.
- Research Hub UI: 6/6 simulated DOM checks passed; the malicious HTML title was rendered inert. The repository includes runnable Node test `app/tests/research-hub-ui.test.js`, but the full Android WebView was not installed.
- JUnit regression sources `ResearchCoreTest.kt` and `ResearchGroundingTest.kt` are present. Gradle tests remain **UNVERIFIED**.

## Engineering backlog

1. P0: Execute actual Android SDK 34 build and JUnit; verify ResearchStore SQLite creation, SQL LIKE behavior, file retention, WebView bridge, and manual source failures.
2. P0: Execute standalone local LiteRT-LM pilot on a compatible arm64 Android phone with an official `.litertlm` model. Measure true token output and resource use before integration.
3. P1: Once pilot passes, define a stable, consent-driven `LocalGenerationBackend` interface for ChatRunner and feed retrieval citations to a bounded RAG prompt. Mark fetched source texts as untrusted to prevent prompt injection.
4. P1: Add export/import of cached research metadata and explicit retention controls; source cooldown/ETags; unit tests for retries/rate limits.
5. P1: Independent factual corroboration beyond domain count, source credibility policies and fact-check links. Never label aggregated headlines as verified facts.
6. P2: Optional WorkManager scheduled jobs only with user opt-in, Android battery/runtime limits, and provider terms respected.
7. P2: Portable agent skill manifests/MCP in a separately permissioned environment after local engine and Android build gates pass.

## Preservation

This feature is isolated on `feat/lola-research-agents-litert-experiment-20261031`, based on draft PR #239. Do not merge or close PR #239 or PR #230. Keep all new LLM binaries **out of Git**. No background runner, model download or deployment is performed by creating this branch.
