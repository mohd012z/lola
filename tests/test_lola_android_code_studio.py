"""Code Studio separated-pages + draft-handoff gate tests.

Source-level gate (no local Android SDK): proves the GATE itself — passes on the
real tree, passes on a synthetic tree carrying the handoff wiring, fails when
the Editor→Review handoff is removed, and makes 0 model calls. The JVM behavior
tests (CodeDraftStoreTest: validation, submit/consume/clear, injectable clock)
run in the Android APK CI job.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_code_studio import run_android_code_studio_smoke

REAL = Path(__file__).resolve().parent.parent

STORE_KT = textwrap.dedent("""\
    package com.msa.lola.coding

    data class CodeDraft(
        val path: String,
        val replacement: String,
        val sentAt: Long,
    ) {
        init {
            require(path.isNotBlank()) { "draft path must not be blank" }
            require(replacement.isNotEmpty()) { "draft replacement must not be empty" }
        }
    }

    class CodeDraftStore(private val now: () -> Long = System::currentTimeMillis) {
        private var draft: CodeDraft? = null

        @Synchronized
        fun submit(path: String, replacement: String): CodeDraft {
            val d = CodeDraft(path, replacement, now())
            draft = d
            return d
        }

        @Synchronized
        fun current(): CodeDraft? = draft

        @Synchronized
        fun has(): Boolean = draft != null

        @Synchronized
        fun clear() {
            draft = null
        }
    }
    """)

EDITOR_KT = textwrap.dedent("""\
    package com.msa.lola.coding

    @Composable
    fun CodeSourceEditor(workspace: File, onAskAi: (String) -> Unit, draftStore: CodeDraftStore, onSendToReview: () -> Unit) {
        var selectedPath by remember { mutableStateOf("") }
        var source by remember { mutableStateOf("") }
        var edited by remember { mutableStateOf("") }
        var dirty by remember { mutableStateOf(false) }
        if (dirty) Text("Unsaved draft. Send it to the Review page to preview and approve.", style = MaterialTheme.typography.labelSmall)
        Button(onClick = {
            if (selectedPath.isNotBlank()) {
                draftStore.submit(selectedPath, edited)
                onSendToReview()
            }
        }, enabled = dirty && selectedPath.isNotBlank()) { Text("Send to Review") }
    }
    """)

REVIEW_KT = textwrap.dedent("""\
    package com.msa.lola.coding

    @Composable
    fun CodePatchReview(workspace: File, onAskAi: (String) -> Unit, draftStore: CodeDraftStore) {
        val pendingDraft = draftStore.current()
        LaunchedEffect(pendingDraft) {
            if (pendingDraft != null) {
                relativePath = pendingDraft.path
                replacement = pendingDraft.replacement
                invalidate()
                runPreview()
                status = "Draft received from Editor — previewed, nothing written."
            }
        }
        fun runPreview() {
            scope.launch { patcher.propose(relativePath, replacement) }
        }
        result.onSuccess { receipt = it; proposal = null; draftStore.clear(); status = "Applied locally. Tests NOT RUN." }
    }
    """)

WORKSPACE_KT = textwrap.dedent("""\
    package com.msa.lola.coding

    @Composable
    fun OfflineCodingWorkspace(onAskAi: (String) -> Unit) {
        val draftStore = remember { CodeDraftStore() }
        var activePage by remember { mutableStateOf("Files") }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("Files", "Editor", "Review").forEachIndexed { position, page ->
                SegmentedButton(
                    selected = activePage == page,
                    onClick = { activePage = page },
                    shape = SegmentedButtonDefaults.itemShape(position, 3),
                    label = { Text(page) },
                )
            }
        }
        when (activePage) {
            "Editor" -> CodeSourceEditor(root, onAskAi, draftStore) { activePage = "Review" }
            "Review" -> CodePatchReview(root, onAskAi, draftStore)
            else -> Text("files")
        }
    }
    """)

CHAT_KT = textwrap.dedent("""\
    package com.msa.lola.chat

    @Composable
    fun LolaLiveChatScreen(bridge: LolaChatBridge) {
        var showSettings by remember { mutableStateOf(false) }
        if (showSettings) {
            LolaProviderSettingsScreen(configRepo, secrets, factory) { showSettings = false }
            return
        }
        DisposableEffect(Unit) { onDispose { bridge.cancelAll() } }
        Button(onClick = {
            if (!bridge.stopCurrent()) state = ChatBridgeState.Stopped
        }) { Text("Stop") }
    }
    """)

STORE_T_KT = textwrap.dedent("""\
    package com.msa.lola.coding

    class CodeDraftStoreTest {
        @Test fun submitStoresDraftWithInjectedClock() {}
        @Test fun clearConsumesDraft() {}
        @Test fun rejectsBlankPath() {}
        @Test fun rejectsEmptyReplacement() {}
    }
    """)


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    base = "android/app/src"
    _write(tmp, f"{base}/main/java/com/msa/lola/coding/CodeDraftStore.kt", STORE_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/coding/CodeSourceEditor.kt", EDITOR_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/coding/CodePatchReview.kt", REVIEW_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/coding/OfflineCodingWorkspace.kt", WORKSPACE_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/chat/LolaLiveChatScreen.kt", CHAT_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/coding/CodeDraftStoreTest.kt", STORE_T_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_code_studio_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_code_studio_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_missing_draft_store_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    (root / "android/app/src/main/java/com/msa/lola/coding/CodeDraftStore.kt").unlink()
    r = run_android_code_studio_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["draft_data_class_validated"] is False


def test_editor_without_send_to_review_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/coding/CodeSourceEditor.kt"
    # remove the submit line entirely so the check cannot pass
    p.write_text(EDITOR_KT.replace("draftStore.submit(selectedPath, edited)\n", ""), encoding="utf-8")
    r = run_android_code_studio_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["editor_send_to_review"] is False


def test_review_without_draft_prefill_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/coding/CodePatchReview.kt"
    p.write_text(REVIEW_KT.replace("LaunchedEffect(pendingDraft)", "LaunchedEffect(Unit)"), encoding="utf-8")
    r = run_android_code_studio_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["review_prefills_pending_draft"] is False


def test_workspace_without_shared_store_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/coding/OfflineCodingWorkspace.kt"
    p.write_text(WORKSPACE_KT.replace("remember { CodeDraftStore() }", "remember { 0 }"), encoding="utf-8")
    r = run_android_code_studio_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["workspace_owns_shared_draft_store"] is False
