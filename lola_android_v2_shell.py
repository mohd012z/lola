"""Source-level gate — the v2 shell (bottom nav) + Works folder import.

Pins Anam's asks: "please use lola aigentic ui" (the LAYOUT — the old app's
fixed bottom nav: Chat / Works / Models / Plugins / Settings) and "how to
import any document in folder". The v2 shell is the default screen (the old
app was tabbed); Works imports a SAF folder and reads every supported
document off-device (PDF + OCR + images + office); the imported corpus feeds
the chat ("ask about them").

Source-level (stdlib, 0 model calls) like the other Android gates; the JVM
DocumentWorksTest + real APK exercise it at runtime.
"""

from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_v2_shell_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    ma = _read(main / "MainActivity.kt")
    shell = _read(main / "shell/LolaV2Shell.kt")
    works = _read(main / "works/DocumentWorks.kt")
    works_ui = _read(main / "works/WorksTabScreen.kt")
    chat = _read(main / "chat/LolaLiveChatScreen.kt")
    works_t = _read(test / "works/DocumentWorksTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. The v2 shell exists with the old app's bottom nav (the LAYOUT).
    checks.append(("v2_shell_exists",
                   "fun LolaV2Shell(" in shell
                   and "private fun BottomNav(" in shell))
    # 2. The nav is the old app's 5 tabs (Chat/Works/Models/Plugins/Settings).
    checks.append(("v2_nav_tabs",
                   'listOf("Chat", "Works", "Models", "Plugins", "Settings")' in shell))
    # 3. The shell is the DEFAULT screen (the app is tabbed again, not a bare
    #    single chat screen).
    checks.append(("shell_is_default_screen", "LolaV2Shell(" in ma))

    # 4. Works reads a FOLDER recursively (walkTopDown) and copies the SAF
    #    tree into a local dir (SAF uris aren't plain paths).
    checks.append(("works_folder_walk",
                   "fun importTree(" in works and "walkTopDown()" in works
                   and "fun copyTreeToDir(" in works))
    # 5. Works reads each doc OFF-DEVICE via the same DocumentReader (PDF
    #    text -> on-device OCR for scans -> images -> office).
    checks.append(("works_offline_read",
                   "reader.read(f)" in works and "DocumentReadResult.Text" in works
                   and "DocumentReadResult.OcrNeeded" in works))
    # 6. Works UI = pick a folder (SAF OpenDocumentTree) -> import -> ask.
    checks.append(("works_ui_picker",
                   "OpenDocumentTree" in works_ui and "importTree" in works_ui))
    # 7. The corpus feeds the chat ("ask about them"); no corpus => unchanged
    #    (the worksCorpus param is optional, default null).
    checks.append(("corpus_feeds_chat",
                   "worksCorpus" in chat and "promptContext" in works))
    # 8. JVM tests cover the Works import + prompt-context budget.
    checks.append(("works_jvm_tests",
                   "class DocumentWorksTest" in works_t
                   and "importTree(" in works_t
                   and "promptContext(" in works_t))

    failed = [c for c, ok in checks if not ok]
    return {
        "module": "lola_android_v2_shell",
        "phase": 5,
        "passed": not failed,
        "checks": [{"check": c, "ok": ok} for c, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_android_v2_shell_smoke(), indent=2, ensure_ascii=False))
