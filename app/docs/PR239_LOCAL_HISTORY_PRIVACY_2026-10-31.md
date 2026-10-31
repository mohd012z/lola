# LOLA PR #239 — local-document history egress repair

## Root cause, evidence and affected surfaces

**Source-confirmed defect:** agent tool observations from `read_work_file` and
`read_folder_file` were written into the persisted assistant reply. On a later
ordinary cloud chat turn, `ChatRunner` loaded that reply from disk and passed
it to `ChatClient` as prior conversation history. The wire-message filter
previously allowed every `assistant` entry; the earlier one-time file-sharing
denial was not preserved as transport metadata.

A one-message approval is **not** permission to send file-derived responses on
future turns. This was a cross-turn confidentiality boundary defect; no live
API exploit or external disclosure has been observed or claimed.

## Repair on the PR #239 branch

- `ChatRunner` persists agent replies with `assistant_local` when the plan
  involves a local file read, whether or not one-time disclosure was approved;
  deterministic no-provider agent replies are also tagged local-only.
- `ChatClient.wireMessages` sends only supported user and cloud-safe assistant
  history roles, excluding `assistant_local`, `agent` and `tool`.
- `ChatHistoryPrivacy` also excludes legacy assistant replies containing the
  known `(L0:local)`, `[L0 · no provider enabled]` and
  `[Local-only observations` prefixes/markers.
- The main WebView, mini-chat and overlay still display local-only messages,
  with explicit provenance labels. Text exports label them local-only.
- Existing source test assertions were revised; new JUnit regressions verify
  the file-content sentinel stays out of the *wire* on the next provider turn.
- Standalone no-Android-dependency Kotlin cases are in
  `app/tests/ChatHistoryPrivacySmoke.kt`.

## Execution evidence — 31 October 2026

Executed in a local JDK 21 / Kotlin 1.9.0 / Node 22 environment:

```bash
cd app
kotlinc app/src/main/java/com/lola/aigentic/ChatHistoryPrivacy.kt \
  tests/ChatHistoryPrivacySmoke.kt -include-runtime -d /tmp/lola-history-smoke.jar
java -jar /tmp/lola-history-smoke.jar
node --test tests/build-local-apk.test.js
bash -n build-local-apk.sh
```

- **PASS**: real committed `ChatHistoryPrivacy.kt` compiled and 10/10 cases passed in the initial source review, then 11/11 after the offline user-message regression.
- **PASS**: Git blob SHA of compiled source
  `ba0e82f328cc2db9c7e1047e3b1dcb1a1e8f21fd`
  matched the GitHub read-back.
- **PASS**: real committed smoke test blob
  `bd497203b95258542e69122cfbfd23ea20d91b1a`
  matched GitHub read-back.
- **PASS**: five independent mocked build-script tests; Bash syntax passed.
- **BLOCKED**: executing `bash build-local-apk.sh` failed fast:
  `Set ANDROID_HOME to an installed Android SDK directory.`
- **UNVERIFIED**: full Android Gradle/JUnit suite, Android lint, APK build,
  signature/zip alignment, physical install, WebView/overlay integration and
  live cloud round trips.

These standalone tests verify the isolated Kotlin filter, **not** the full
Android application or the end-to-end `ChatRunner` JUnit regression.

## Additional considerations

New offline prompts use a local-only role and remain excluded from outbound
history. Older untagged user prompts still require a separate migration or
explicit history-consent design. The current change
prevents known **assistant reply** leakage of local-file observations but
should not be represented as a complete historical privacy migration.

## Remaining release gates

1. Run `:app:testDebugUnitTest`, `:app:lintDebug` and `:app:assembleDebug`
   with a real SDK 34 installation, preserving complete logs.
2. Run new ChatRunner and PluginLayer JUnit privacy regressions in that suite.
3. Verify APK signing, ZIP alignment, checksum, installation and app launch.
4. On a test provider endpoint, prove a file-read with consent OFF sends zero
   excerpt bytes both immediately and in subsequent turns.
5. Repeat with one-time consent ON: original approved response only; no
   automatic disclosure on the next turn. Test restart/session switching.
6. Do not merge or distribute until all gates pass; issue #231 remains open,
   GitHub billing stays unchanged and no paid model requests are required.

**Disposition: DRAFT / RELEASE HOLD.** Original PR #230 remains untouched.

## Follow-up: offline-origin user messages (31 October 2026)

A second source-confirmed risk existed in the request path:
`ChatRunner` stored user prompts under role `user` even when no provider was
enabled. On a later cloud-enabled turn, the legacy wire-history filter would
send that previously offline-only user prompt as conversation context.

**Narrow fail-closed repair:**

- New offline-origin messages are persisted as `user_local`; enabled-provider
  requests continue to use ordinary `user`. The OpenAI wire history filter
  excludes `user_local` and `assistant_local`.
- Three WebView message renderers, overlay and text export display
  `user_local` as a normal user message with a local-only provenance label
  where appropriate.
- New `ChatRunnerTest` JUnit regression switches from no provider to an
  enabled provider and checks an offline secret never appears in outbound wire
  messages while remaining in the local chat log.
- `PluginLayerTest` now includes `user_local` in its filtered history.
- Committed source smoke test updated: `ChatHistoryPrivacySmoke.kt` now has
  **11/11 passing standalone Kotlin assertions**, including `user_local`.
  GitHub blob `067d4543fce468492dfed50a2596bdca6565711b` was matched by
  `git hash-object` for the actual Kotlin source compiled locally.
- Mocked build script: 5/5 PASS; `bash -n`: PASS. The Android Gradle/JUnit,
  lint, APK, signing, installation and real provider request remain UNVERIFIED.

**Legacy migration limitation:** older offline user prompts were stored with
role `user` and have no reliable stored origin flag. This narrow repair cannot
distinguish them from legitimate prior remote prompts. Do **not** claim a
complete legacy-history migration. A future update should avoid uploading
historical untagged user messages until their egress provenance or explicit
session-history consent can be established.

**Release disposition remains HOLD and all PRs remain unmerged.**
