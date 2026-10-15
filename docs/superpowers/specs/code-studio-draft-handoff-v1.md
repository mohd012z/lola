# Code Studio: separated pages + Editor→Review draft handoff (v1)

Status: implemented (PR #217, stacked on #216)
Slice owner: Aliph (for Anam: "find weakness and improve, for coding editing make different pages")

## Problem

The coding stack (#208–#216) built an offline code workspace whose pages are
separate FILES/EDITOR/REVIEW — but the split was cosmetic. The Editor page
told the user: *"Unsaved draft. Copy it into the Review page to preview and
approve."* Separate pages with no shared state are three disconnected forms,
not a workflow. And the whole coding surface (12 commits, 4 new Kotlin files)
carried **no source gate, no lola.py registration, no toolchain path trigger**
— unlike every AI-stack slice. A regression in the coding UI could not be
detected by the python gate layer.

## Design

Principle: pages share state through ONE workspace-owned object, never through
the user's clipboard.

### coding/CodeDraftStore.kt (new, pure JVM)

- `data class CodeDraft(path, replacement, sentAt)` — validated on
  construction: blank path or empty replacement is rejected
  (`require`), so an un-sendable draft can never enter the store.
- `class CodeDraftStore(now: () -> Long = System::currentTimeMillis)` —
  `submit(path, replacement): CodeDraft` (replaces any previous draft),
  `current(): CodeDraft?`, `has(): Boolean`, `clear()`. All accessors
  `@Synchronized` (codebase convention — see ConversationMemory /
  SafeCodePatch); injectable clock for deterministic tests.

### Editor page (coding/CodeSourceEditor.kt)

Gains a **`Send to Review`** button (enabled only for a dirty draft on a
loaded file): `draftStore.submit(selectedPath, edited)` + page switch. The
"Copy it into the Review page" instruction is replaced by the handoff.

### Review page (coding/CodePatchReview.kt)

Gains a `LaunchedEffect(pendingDraft)`: a draft in the store pre-fills both
the path and replacement fields and **auto-previews** (no second tap).
**Consume-once**: the store is cleared when a proposal is applied, so
revisiting the page starts fresh instead of re-applying a stale draft.

### Workspace (coding/OfflineCodingWorkspace.kt)

Owns `remember { CodeDraftStore() }` and passes it to both pages; keeps the
Files/Editor/Review `SingleChoiceSegmentedButtonRow` (the separate-pages
shape). The store lives at the workspace level so a draft survives the page
switch.

### Invariants preserved

- Chat screen behavior untouched (P45 `DisposableEffect` cancelAll, Stop,
  Provider entry point) — the gate asserts those markers stay present.
- Privacy: coding context stays LOCAL_ONLY (forced by #213, unchanged).
- No write without Apply confirmation (SafeCodePatch, unchanged).

## Gate + registration (first for the coding surface)

- `lola_android_code_studio.py` — 13 source-level checks, stdlib, 0 model
  calls: store validation + semantics + injectable clock; Editor
  send-to-review wiring (gated on dirty draft); Review pre-fill +
  auto-preview + consume-once; workspace store ownership + both pages wired +
  page split present; chat P45/settings markers intact; JVM test present.
- `tests/test_lola_android_code_studio.py` — real-tree pass, synthetic-tree
  pass, 4 falsification tests (missing store / no send-to-review / no
  prefill / no shared store → gate fails on the right check).
- `lola.py --android-code-studio-smoke` + `lola_stack_verify.py`
  (`android_code_studio` stage) + `toolchain-check.yml` (push/PR path lists,
  py_compile list, smoke step).

## JVM tests

`CodeDraftStoreTest` (6 tests): submit with injected clock, default clock
monotonic, submit-replaces, consume-once clear (+ idempotent), blank-path
rejection, empty-replacement rejection. Runs in the Android APK job (no local
SDK).
