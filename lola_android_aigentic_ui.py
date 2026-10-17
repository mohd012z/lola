"""Source-level gate — the LOLA Aigentic UI combined into native lola (recheck #5).

Anam (2026-10-17): "please use lola aigentic ui and combine in lola" + the
screenshot fixes (no status-bar overlap, agent selection above the chat box,
verify manage-model/cloud-provider). All source-level (stdlib, 0 model
calls); the runtime behaviour is exercised by the JVM tests + the real APK.

The old WebView app's identity (commit 1b640d8, assets/index.html) is a
dark-navy theme; this gate pins that it is now the NATIVE app's Material3
theme (app-wide) and that the three fixes are in place.
"""

from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent

_PHASE = 5


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_aigentic_ui_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"

    ma = _read(main / "MainActivity.kt")
    theme = _read(main / "theme/LolaAigenticTheme.kt")
    screen = _read(main / "chat/LolaLiveChatScreen.kt")

    checks: list[tuple[str, bool]] = []

    # 1. The Aigentic theme exists and ports the old app's dark-navy palette
    #    (the hex values are the exact --bg/--panel/--accent from index.html).
    checks.append(("aigentic_theme_file",
                   "fun LolaAigenticTheme(" in theme
                   and "darkColorScheme(" in theme))
    checks.append(("aigentic_palette",
                   "0xFF07101C" in theme  # --bg
                   and "0xFF77A9FF" in theme  # --accent
                   and "0xFF101A2D" in theme  # --panel
                   and "0xFF273A59" in theme  # --line
                   and "0xFFEDF4FF" in theme))  # --text

    # 2. The theme is applied APP-WIDE at the composition root (every screen
    #    inherits it) — not left as the default light MaterialTheme.
    checks.append(("theme_applied_in_mainactivity",
                   "LolaAigenticTheme {" in ma and "import com.msa.lola.theme.LolaAigenticTheme" in ma))

    # 3. Recheck #5: no status-bar / notification overlap — edge-to-edge
    #    window + the content Surface is pushed below the status bar.
    checks.append(("edge_to_edge_enabled",
                   "enableEdgeToEdge(" in ma))
    checks.append(("content_insets_below_status_bar",
                   "statusBarsPadding()" in ma))

    # 4. Recheck #5: agent SELECTOR above the chat box (pill chips from the
    #    persisted roster; "no agent" = plain prompt).
    checks.append(("agent_selector_above_composer",
                   "fun AgentPill(" in screen
                   and "agentRoster" in screen
                   and "AgentPill(" in screen
                   and "no agent (plain prompt)" in screen))
    # The selector writes through to the bridge (observable mirror), so a tap
    # actually changes what answers.
    checks.append(("agent_selector_wires_bridge",
                   "bridge.selectedAgent = a" in screen
                   and "selectedAgent = a" in screen))

    failed = [c for c, ok in checks if not ok]
    return {
        "module": "lola_android_aigentic_ui",
        "phase": _PHASE,
        "passed": not failed,
        "checks": [{"check": c, "ok": ok} for c, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_android_aigentic_ui_smoke(), indent=2, ensure_ascii=False))
