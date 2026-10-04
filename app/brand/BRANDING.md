# LOLA Aigentic — brand & description

## Wordmark / name
**LOLA Aigentic** — package `com.lola.aigentic`, label "LOLA Aigentic".

## Tagline (short)
> Your pocket LOLA — a portable AI runtime that shows you exactly what it can do.

## Description (app store / README)

LOLA Aigentic is the **portable edition of the single LOLA cognitive runtime**
for Android. It is not a wrapper around one cloud model — it is a small,
honest runtime where the **capability envelope changes with what your device
actually has**:

- **Chat** — multi-session conversations with full history and recall. Start a
  new chat, rename, delete, or reopen any old one. Attach files from your
  Works as context.
- **Works** — file workspaces. Import individual files (copied in) or
  **import a whole folder by reference** (nothing is copied — the model lists
  the folder and reads the specific files it needs, on demand).
- **Models** — import GGUF files straight from Android storage. Every file is
  header-validated (magic, version, tensors, params), sha256-fingerprinted,
  and listed with its provenance. The **active** model is what the local
  capability rungs (L5/L6) bind to.
- **Agent** — an autonomous mode where an enabled provider plans steps from a
  **fixed local tool vocabulary** (list models/works/sessions, list a folder,
  read a file) and a deterministic executor runs them. The model proposes; it
  never executes. With no provider, it degrades to labeled L0 steps — it will
  not pretend.
- **Plugins** — OpenAI-compatible providers you configure yourself (base URL,
  model, key stored on-device in a 0600 file, redacted in the UI). Enabling a
  provider is what unlocks L7-external answers.
- **Settings** — font size (auto-scales the UI), real Android TTS with rate +
  test, chat style, system template, standing instruction — all per device.

**The evidence contract.** Every reply is stamped with what it relied on:
L0 local status, L1 observed, L2 cited-local, L3 inferred (the ceiling for
model output), L7 external provider, L8 human escalation. Same protocol
(`lola-kernel/v1`), same evidence classes (E0–E6), same memory model (`lks/v1`)
as the web and desktop runtimes — only the envelope differs.

**Honest limits.** This runtime stores and validates GGUF models and drives
them into the capability envelope; on-device GGUF *inference* (running the
weights) requires the native llama.cpp engine and is a separate phase. CPU
heavy-lift (imports, agent runs) auto-throttles when the device is hot, idle,
or low-battery — one process at a time, yielding to the OS.

## Mark (logo)

- **Glyph**: a rounded **L** (the LOLA letter) in brand blue `#77A9FF` on a
  deep-navy tile `#08111F`, with a small **evidence dot** in green `#58D7A7`
  at the top-right — the brand's honesty signal (every claim carries its
  evidence level).
- **Files**:
  - `app/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` — adaptive icon
    (API 26+), bg `ic_lola_bg` + fg `ic_lola_fg` + monochrome for themed icons.
  - `app/app/src/main/res/mipmap-anydpi/ic_launcher.xml` — legacy vector
    launcher (API 24–25).
  - `app/app/src/main/res/drawable/ic_lola.xml` — full-bleed mark (docs/brand).
  - `app/brand/lola-mark.svg` — scalable vector for web/docs.
- **Clear space**: keep the tile's full square around the glyph; never crop
  the evidence dot.
- **Monochrome**: the fg layer doubles as the monochrome asset (themed icons).

## Colors

| Token      | Hex       | Use                          |
|------------|-----------|------------------------------|
| navy       | `#08111F` | tile / app background        |
| brand blue | `#77A9FF` | the L glyph / primary accent |
| evidence   | `#58D7A7` | the dot / verified / success |
| panel      | `#101A2D` | cards                        |
| line       | `#273A59` | borders                      |
| text       | `#EDF4FF` | primary text                 |
| muted      | `#9FB1CC` | secondary text               |
| warn       | `#FFC45E` | warnings                     |
| bad        | `#FF6B80` | errors                       |

> Trademark note: "LOLA Aigentic" and the mark are used by the team for this
> runtime. Registering as a formal trademark is a legal step the owner should
> take; this file documents the design system so usage stays consistent.
