# Hermes Mobile H1–H13 Code-Writing Checklist

Status legend: `[x]` code written on implementation branch; runtime verification intentionally deferred to later CHECK phase.

- [x] H1 Workspaces / projects / files / staged preview primitives — `lola_hermes_workspace.py`
- [x] H2 Governed terminal / process / code execution contracts — `lola_hermes_execution.py`
- [x] H3 Safe web / search / browser contracts — `lola_hermes_web_browser.py`
- [x] H4 Memory / session-oriented recall primitives / skills — `lola_hermes_memory_agents.py`
- [x] H5 TaskGraph / bounded delegation — `lola_hermes_memory_agents.py`
- [x] H6 Scheduling / automation lifecycle — `lola_hermes_scheduler_connectors.py`
- [x] H7 ConnectorBus / MCP / provider configuration — `lola_hermes_scheduler_connectors.py`
- [x] H8 Vision / voice / image / video provider contract — `lola_hermes_media_device.py`
- [x] H9 Android DeviceBridge / DesktopBridge contract — `lola_hermes_media_device.py`
- [x] H10 Messaging / integrations facade — `lola_hermes_integrations.py`
- [x] H11 AUTO portrait / landscape reflow policy and priority order — `lola_hermes_mobile_layout.py`
- [x] H12 COOL_CPU / low-RAM / thermal / battery governor — `lola_hermes_resource_governor.py`
- [x] H13 Verification/parity checklist infrastructure — `lola_hermes_verification.py`
- [x] Composition root wiring H1–H13 — `lola_hermes_runtime.py`

## Deliberately deferred until CHECK phase

- Execute unit/integration tests and repair failures.
- Wire concrete Android UI files after mapping the actual APK/UI module (the repository `android/` tree currently visible on this branch is AURA native C/C++ infrastructure, not the Work Chat application UI source).
- Supply/test concrete network/browser/MCP/media/remote-exec providers and credentials where required.
- Measure CPU, RAM, thermal and battery behavior on Android runtime/device.
- Verify accessibility/device-control behavior only after explicit Android enablement.
- Generate final GREEN/YELLOW/RED parity matrix from measured/tested evidence.

Code-written does not mean behavior-verified. No H-stage is marked runtime GREEN by this checklist.
