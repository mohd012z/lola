# Capability Envelope v1 — one kernel, three runtimes

Date: 2026-10-04
Directive source: Anam (2026-10-04, chat 30006405): *"We need one LOLA
cognitive runtime whose capability envelope changes depending on where it
runs: Android = portable LOLA. Web = universal LOLA. Desktop/server = heavy
LOLA. Same Kernel, same protocol, same evidence semantics, same memory
model."* Plus the companion GUI asks: GGUF import into Android storage, GUI
re-organization, button-function recheck, auto display resolution with
resize, and editable parameters (template, instruction, chat-style, profile,
font size, TTS).

## What this is

Three new deterministic, stdlib-only, zero-model modules, plus the mobile
GUI wiring that exposes them:

1. **`lola_gguf.py`** — the deferred "lola can read gguf" piece (it was marked
   *deferred, needs real GGUF files* in `lks-study-v1.md`). A streaming GGUF
   **header** reader (magic/version/metadata/tensor descriptors, no weight
   payload), a `ModelStore` that **imports a GGUF into local/Android storage**
   with sha256 provenance + a JSON sidecar, and a deterministic writer used as
   the test fixture and round-trip inverse.
2. **`lola_capability_envelope.py`** — the directive made concrete. An
   *envelope* is exactly *what the runtime registers*: which model tiers exist
   (from the GGUF store), whether network is present, whether a human is
   available, and the budget. It composes the existing kernel rather than
   re-implementing it: the `lola_model_tiers.TierRegistry` is the shared run
   layer, `lola_cognition_ladder.smallest_capability` is the single shared
   decision path, and `lola_lks` is the one shared memory model (E0-E6
   evidence classes). `portable_envelope` (Android), `universal_envelope`
   (Web), `heavy_envelope` (Desktop/server) carry the **identical**
   `PROTOCOL_VERSION` / `MEMORY_MODEL` / `EVIDENCE_CLASSES`, so "same kernel"
   is checkable, not asserted.
3. **`lola_preferences.py`** — the editable-parameter layer: range-checked
   `Preferences` (font size, TTS enable/rate, system template, standing
   instruction, chat style) + named save/list/get/`ProfileStore` with atomic
   writes, active-profile fallback, and corrupt-file tolerance.

### The GGUF→envelope link (the heart of the directive)

Importing a GGUF is what makes a runtime *more capable*. `_build_tiers` maps
each imported model's parameter count to a ladder rung:

- `< 2e9` params → `tiny_local` (L5)
- `>= 2e9` params → `large_local` (L6)
- unknown header params → treated as small (conservative)

So an offline Android with no model reaches only `L0-L4,L8`; the **same
kernel** with a 1.1B GGUF imported reaches `L5`; with a 7B GGUF, `L6`; with
network, `L7`. Nothing about the protocol, evidence semantics, or memory model
changes — only the registered tiers and reachable rungs do.

## GUI (lola_mobile.py)

- **Model Store card**: `.gguf` file picker → `POST /api/models/import` (raw
  binary, 10 GB cap) → validated + copied to `.lola-mobile/models/` with a
  sidecar. Lists imported models (arch, params, version, size, sha256) with
  per-model Remove.
- **Capability envelope line** under the model card: shows the live
  `reachable_levels` for the detected runtime and which rungs are excluded
  and why; prompts "import a GGUF to unlock L5/L6" when offline Android has
  no model.
- **Display & Assistant card**: font-size slider (10-40, rem-scaled), TTS
  toggle + rate (0.5-2.0, via browser `speechSynthesis`), chat-style select,
  system-template + standing-instruction textareas, named profile Save.
- **Auto display resolution / resize**: `html{font-size:var(--fs)}` with
  `--fs` user-controlled (16px default); `viewport-fit=cover` + removed
  `user-scalable=no` so pinch-zoom resize works; safe-area padding already
  present.
- **Button-function recheck (evidence)**: the 24 `loadReader(view)` buttons
  were audited against `loadReader`'s `if/else` chain — every view has a real
  branch (no dead button). The pre-existing APK upload path (`/api/upload`)
  was left untouched; GGUF is a **separate** `.gguf` endpoint so the APK
  scanner is unaffected.

### New HTTP endpoints

| Method | Path | Payload |
|---|---|---|
| GET | `/api/models` | model list + store path |
| POST | `/api/models/import` | raw `.gguf` body (`X-Filename`) or `{"path","model_id"}` |
| POST | `/api/models/remove` | `{"model_id"}` |
| GET | `/api/envelope?runtime=android|web|desktop` | envelope dict |
| GET | `/api/profiles` | profile list + active + chat styles |
| POST | `/api/profiles/save` | `{"name","preferences"}` |

## Evidence

Format-constant provenance (the binary-format rule): header layout + value
types verified against the ggml-org spec and the `llama.cpp` `gguf.h` C
header, **and** against real artifacts (see real-scale below) — not from
memory.

- RED (gap proven before fix), current main `22f2086`:
  - `lola_mobile.py:1152` `if not name.lower().endswith(".apk")` — the upload
    endpoint hard-rejects any non-`.apk`; there was **no GGUF import path**.
  - `grep -c 'api/models\|api/settings\|api/envelope' lola_mobile.py` → `0`.
- GGUF parser validated on a real artifact (2 MB header range of
  TinyLlama-1.1B-Chat Q4_K_M): `version 3 | tensors 201 | kv 23 |
  arch 'llama' | ctx 2048 | file_type 15 (MOSTLY_Q4_K_M) |
  total_params 1100048384 | issues ()`, `tokenizer.ggml.tokens len 32000`.
  (1,100,048,384 = the published 1.1B param count — independent confirmation
  the field offsets are correct.)
- Test counts: baseline **742 passed** → after this work **811 passed**
  (+69: `test_gguf.py` 21, `test_capability_envelope.py` 15,
  `test_preferences.py` 18, `test_mobile_endpoints.py` 11, +4 collision
  tests). Exact smokes: `--gguf-smoke` 18 checks, `--envelope-smoke` 30
  checks, `--preferences-smoke` 20 checks. `--stack-verify` →
  `passed: True, modules: 32, failed: [], missing: []`.
- Live-server proof (real HTTP against `lola_mobile.py --port 8971`):
  - `POST /api/models/import` with the real TinyLlama header →
    `{"ok": true, "model": "llama", "sha256": "6acee0a2…",
    "size_bytes": 2097152}`.
  - same file imported a 2nd time (auto-id collision) → `llama-63c63f`
    (suffixed, both kept); original filename preserved in the sidecar.
  - `POST` of a non-GGUF → `{"error": "bad GGUF magic b'not ' (expected
    b'GGUF')"}`.
  - envelope after import: android `L0-L4,L5,L8` (L6/L7 excluded with
    reasons); web/desktop add `L7`.
  - `POST /api/profiles/save` font 22/tts/detailed → ok; font 999 →
    `{"error":"font_size must be an int in [10,40], got 999"}`.

### Real-scale (full 638 MB model)

- Full-file download: TinyLlama-1.1B-Chat Q4_K_M, 638 MB (668,788,096 bytes),
  sha256 `9fecc3b3cd76bba89d504f29b616eedf7da85b96540e490ca5824d3f7d2776a0`.
- `read_gguf_header` on the **full** file: header parsed in **0.24 s**,
  streaming (bounded buffer, 64 MB cap) — does NOT load the 638 MB payload.
  `total_params = 1,100,048,384` (identical to the 2 MB-head parse and the
  published 1.1B count), `version 3 | tensors 201 | kv 23 | alignment 32 |
  file_type 15 (Q4_K_M) | issues ()`.
- `ModelStore.import_model` on the **full** file: **0.96 s**,
  `sha256 matches file: True`, sidecar written, listed + removed cleanly.

## Out of scope (deferred, stated)

- **On-device inference.** This imports/validates/stores GGUF and exposes the
  *envelope* (which rungs are reachable). Actually *running* a GGUF on
  Android needs a native inference engine (llama.cpp) — a separate, large
  project, deliberately not in v1.
- **Native Android APK build** (Gradle/Kotlin). The repo is a Python/Termux
  localhost web app; packaging a real APK is a separate phase.

## Weakness pass (self-falsification, 2026-10-04)

- **Writer/reader array desync** — caught by the round-trip tests before the
  real file test: the writer initially emitted a per-element type byte the
  reader (correctly, per spec) does not consume, desyncing nested/array
  metadata by 4 bytes/element. Fixed; nested-array round-trip now passes.
- **`../escape` model id** — the original sanitizer *defused* traversal into a
  harmless literal instead of rejecting it; now an explicitly-passed id that
  isn't a safe single filename component is rejected (`_validate_id`), while
  auto-derived ids are sanitized.
- **Big-endian GGUF** — the spec allows big-endian files; this reader assumes
  little-endian (the default and by far the common case) and does not yet
  detect/parse big-endian. Disclosed as UNKNOWN, not silently mis-parsed.
- **Unknown metadata value type** — parsing stops the metadata loop and
  records an issue rather than guessing a layout (safe: never mis-reads).
