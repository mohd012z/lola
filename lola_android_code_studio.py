#!/usr/bin/env python3
"""Code Studio separated-pages + draft-handoff gate (source-level).

Context: the coding stack (#208-#216) built an offline code workspace with a
Files / Editor / Review split — separate PAGES for browsing, editing, and
reviewing code. But the split was cosmetic: the Editor page told the user to
"Copy it into the Review page to preview and approve" — no shared state, so
the three pages did not actually work together.

This slice makes the pages hand off: a workspace-owned CodeDraftStore passes a
draft from the Editor to the Review (pre-fill both fields + auto-preview,
consume-once after Apply), so the user never copies source by hand between
pages. It also lands the FIRST gate + registration for the whole coding
surface (the earlier coding slices carried JVM tests only — no source gate,
no lola.py flag, no toolchain path trigger).

What is built (deterministic, stdlib-only, no Android, no network):
  - coding/CodeDraftStore: data class CodeDraft(path, replacement, sentAt)
    with require()-validation (blank path / empty replacement rejected);
    submit/current/has/clear, @Synchronized, injectable clock for tests.
  - coding/CodeSourceEditor: gains `Send to Review` (enabled only for a dirty
    draft on a loaded file) -> store.submit + page switch.
  - coding/CodePatchReview: gains a LaunchedEffect on the pending draft that
    pre-fills path + replacement and auto-previews; clears the store on
    Apply (consume-once — a stale draft is never re-applied).
  - coding/OfflineCodingWorkspace: owns `remember { CodeDraftStore() }` and
    passes it to both pages; keeps the Files/Editor/Review
    SingleChoiceSegmentedButtonRow (separate pages, not one scrolling form).

What this gate proves deterministically (stdlib, 0 model calls):
  1. CodeDraftStore — validated draft data class + submit/consume/clear
     semantics + synchronized accessors + injectable clock.
  2. Editor page — Send-to-Review wiring (submit + page switch, gated on a
     dirty draft).
  3. Review page — draft pre-fill + auto-preview + consume-once on Apply.
  4. Workspace — workspace-level store ownership + both pages wired to it +
     the Files/Editor/Review page split present.
  5. The chat screen keeps its P45 lifecycle markers (cancelAll on dispose,
     Stop) and its Provider entry point — the coding UI lives on its own
     pages, not by deleting chat behavior.
  6. JVM test exists (CodeDraftStoreTest — executed in the Android APK job,
     no local SDK).

Usage: python3 lola_android_code_studio.py
"""
from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_code_studio_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    store = _read(main / "coding/CodeDraftStore.kt")
    editor = _read(main / "coding/CodeSourceEditor.kt")
    review = _read(main / "coding/CodePatchReview.kt")
    workspace = _read(main / "coding/OfflineCodingWorkspace.kt")
    chat = _read(main / "chat/LolaLiveChatScreen.kt")
    store_t = _read(test / "coding/CodeDraftStoreTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. CodeDraftStore
    checks.append(("draft_data_class_validated",
                   "data class CodeDraft" in store
                   and "require(path.isNotBlank())" in store
                   and "require(replacement.isNotEmpty())" in store
                   and "val sentAt: Long" in store))
    checks.append(("draft_store_semantics",
                   "fun submit(path: String, replacement: String): CodeDraft" in store
                   and "fun current(): CodeDraft?" in store
                   and "fun has(): Boolean" in store
                   and "fun clear()" in store
                   and "@Synchronized" in store))
    checks.append(("draft_store_injectable_clock",
                   "private val now: () -> Long = System::currentTimeMillis" in store))

    # 2. Editor page: Send to Review
    checks.append(("editor_send_to_review",
                   'draftStore.submit(selectedPath, edited)' in editor
                   and "onSendToReview()" in editor
                   and '"Send to Review"' in editor))
    checks.append(("editor_send_gated_on_dirty_draft",
                   "enabled = dirty && selectedPath.isNotBlank()" in editor))

    # 3. Review page: pre-fill + auto-preview + consume-once
    checks.append(("review_prefills_pending_draft",
                   "LaunchedEffect(pendingDraft)" in review
                   and "relativePath = pendingDraft.path" in review
                   and "replacement = pendingDraft.replacement" in review))
    checks.append(("review_auto_previews_draft",
                   "fun runPreview()" in review
                   and "runPreview()" in review
                   and 'Draft received from Editor' in review))
    checks.append(("review_consumes_draft_on_apply",
                   "draftStore.clear()" in review))

    # 4. Workspace: store ownership + wiring + page split
    checks.append(("workspace_owns_shared_draft_store",
                   "remember { CodeDraftStore() }" in workspace))
    checks.append(("workspace_wires_both_pages",
                   "CodeSourceEditor(root, onAskAi, draftStore) { activePage = \"Review\" }" in workspace
                   and "CodePatchReview(root, onAskAi, draftStore)" in workspace))
    checks.append(("workspace_files_editor_review_pages",
                   'listOf("Files", "Editor", "Review")' in workspace
                   and "SingleChoiceSegmentedButtonRow" in workspace))

    # 5. chat screen P45 + settings markers intact (coding pages must not
    #    delete chat behavior)
    checks.append(("chat_p45_markers_intact",
                   "DisposableEffect(Unit) { onDispose { bridge.cancelAll() } }" in chat
                   and "bridge.stopCurrent()" in chat
                   and "showSettings" in chat
                   and "LolaProviderSettingsScreen" in chat))

    # 6. JVM tests exist
    checks.append(("jvm_draft_store_tests",
                   "class CodeDraftStoreTest" in store_t
                   and "submitStoresDraftWithInjectedClock" in store_t
                   and "clearConsumesDraft" in store_t
                   and "rejectsBlankPath" in store_t
                   and "rejectsEmptyReplacement" in store_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_code_studio",
        "phase": "code-studio-draft-handoff",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_code_studio_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
