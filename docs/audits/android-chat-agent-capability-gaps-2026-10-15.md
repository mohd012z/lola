# LOLA Android capability-gap and integration audit (2026-10-15)

## Confirmed from source

- Main chat UI calls LolaChatBridge.submit, which calls LolaRuntimeController.submit and IntelligenceRouter. BrainToolAgent is not yet reachable from this path.
- BrainToolAgent on feat/brain-tool-agent chooses cloud when cloud.health().ready, without considering the UI routing mode. This branch adds an explicit LOCAL_ONLY gate before cloud.health() to avoid even a potential network health probe.
- LolaToolRegistry exposes local_answer and recall; local_answer currently bridges suspend inference through runBlocking and uses Cancellation.NONE. Cancellation propagation through nested tool calls needs a separate implementation and regression test.
- The current screen presents a single response, not an agent transcript with tool-call evidence.
- Phone attachment handling (PR #204), Python regression gate (PR #198), and full multipage OCR are not proven by the successful #205 Android workflow.

## Required next changes before ready-for-review

1. Add a controller-owned agent execution entry point. Keep LOCAL_ONLY strictly offline, LOCAL_PREFERRED privacy semantics explicit, and prevent silent cloud fallback.
2. Inject the same live provider instance into the controller-owned agent as the normal provider router; do not construct providers in the Compose screen.
3. Add a chat UI toggle/entry point for tool-assisted mode, with a clear source/provider indicator and bounded rounds.
4. Propagate cancellation through the tool registry into local_answer and stop nested inference promptly.
5. Preserve multi-turn transcript, including tool calls/results, across recomposition and rotation.
6. Add JVM tests: LOCAL_ONLY never calls cloud.health or cloud.generate; AUTO cloud tool round-trip; local unavailable; cancel during nested local tool; max-rounds; provider replacement.
7. Verify the Android APK job and all required tests on this PR commit; run on-device tests for GGUF import/offline generation, Work file attachment, OCR, and source-page retrieval.

## Evidence classification

- VERIFIED: source paths and the LOCAL_ONLY guard added on this branch.
- UNVERIFIED: actual Android chat-agent execution, device GGUF offline completion, multi-page OCR, attachment picker behavior, and APK installation.
- RELEASE GATE: do not merge until the implementation and CI/device evidence satisfy the above acceptance tests.

## Dependency

This is a stacked change targeting feat/brain-tool-agent (PR #206), not main. Merge/rebase sequence must be reviewed before integration.
