# Source review and adoption ledger

Baseline LOLA: ab9e36d314d8bbd5691a98b34f7e3f80d916cf3f. Static source review, not execution of upstream tools. Original implementations below are not vendored. No external installer, security tool, remote scan, dynamic hook, or arbitrary command is enabled.

| Repository | Pinned revision | Inspected source | Adaptation | Status |
|---|---|---|---|---|
| mrphrazer/reverser_ai | 1d572da70479ea822875b9350135d7e3402f5557 | README; reverser_ai/gpt/agent.py; function_name_gpt.py | Local model, narrow task, suggested annotations; no original code copied (GPL-2.0) | Research |
| rohitg00/ai-engineering-from-scratch | 37de61e822a7b7054554a94e099cd3bf65d6427b | learn-agent-skills/SKILL.md; certification lesson 14 | Independent eval and observable learning evidence (MIT) | Candidate policy |
| 0x4m4/hexstrike-ai | d689933ff579d839c676c82b231f8e98326c5f04 | README health/recovery/cache descriptions | Tool health and error taxonomy only (MIT); implementation not audited | Research |
| radareorg/radare2 | e39b356f2621df6d7682ea08edd09286bf0921bd | README; doc/sandbox/README.md | Local static inspection adapter; review LGPLv3 and component licenses; no binary bundled | Research |
| zhaoxuya520/reverse-skill | b972ad0e90f26d8f044828f004da22a4a585da12 | README; docs/ARCHITECTURE.md; docs/PACKAGE-SECURITY-AUDIT.md | Scope, readiness, evidence review, journal; no external bootstrap (MIT) | Candidate policy |

## Applied changes
- SQLite FTS4 matchinfo('pcx') ranks phrase coverage, title hits, capped total hits then recency. Existing schema and scope filters unchanged. Top twelve heap; all scoped matching rows scanned. No semantic embeddings.
- /skill candidates derives inert suggestions from existing scoped patch validation counters. No automatic activation or creation. Existing explicit versioned skill commands remain unchanged.
- Desktop SQLite and Kotlin probe reproduced oldest-note exclusion and passed coverage, title, tie, scope, malformed blob. Android instrumentation added; not yet verified at commit time.
- Source: https://www.sqlite.org/fts3.html#the_matchinfo_function

## Remaining acceptance gates
Native multi-turn and acceleration: golden template fixtures and matched ARM64 measurements. Real model accuracy: fixed model hash, seed, strict and semantic scores. Compiler and AST: isolated trusted fixtures, parse/compile/test separate. Vector memory: retrieval recall, scope isolation, delete/restart, resource budget. Skill promotion: independent held-out evaluation plus explicit approval. Multi-agent: checkpoint, cancellation, idempotence. Encryption: migration verification and rollback. UI: offline renderer and WebView isolation. HF: review PR remains unmerged. Radare2: authorized local sample only; dependency, ABI, license and process sandbox review first.

Rollback: revert this commit; no schema or original history mutation.
