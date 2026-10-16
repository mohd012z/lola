# Agent-quality Phase B — answer quality (planner prompt + history) (v1)

Status: implemented (PR pending; slice: "deepdive ai agent in chat, ai
assistant, ai chat bubble" — Phase B of the numbered plan, follows #222
Phase A correctness).
Trigger: two full file-by-file reads of the chat UI surface + brain/engine
agent stack (2026-10-15 deepdive, deleg_658430a6). The "answer quality"
thread — the cloud 27B planner was handed the user message plus two THIN
tool schemas and NOTHING else. Two gaps were verified against source before
the fix; each is covered by a JVM falsification test + source-gate check.

## The gaps (verified, with the evidence)

**G1 — The planner has no system prompt.** `BrainToolAgent.answer`'s
cloud path called `ToolCallAgent.run(prompt, cloud, registry)` with no
`system` argument (it defaulted to null). `ToolCallAgent.run` only prepends
a system message if one is provided — so the cloud model (a 27B general
planner via Minda) saw: the user message + two tool JSON schemas and
nothing else. No persona, no guidance on *when* to use a tool vs answer
directly, no anti-loop rule. Tool usage was model-default luck, and the
27B could not know that `local_answer` must receive a self-contained
question (the local GGUF has no conversation context) or that `recall` is
for mid-loop memory reads.

**G2 — Multi-turn history was built but never sent.** `ConversationMemory.
historyFor()` existed (Phase A wired the *controller* to own one shared
memory and `remember()` both turns) — but the cloud path never called it.
`contextFor()` (the string-collapsed blob) was used only by the `recall`
tool handler. So the cloud got exactly ONE user turn every time; a
follow-up like "what did I just ask?" had no prior turns in `messages[]`
and the planner had to reach for `recall` (an extra round) — or guess.

## The fix (single seam: brain → engine)

1. **`brain/AgentSystemPrompt.kt` (NEW)** — a short, prescriptive planner
   prompt (`object AgentSystemPrompt { val TEXT }` — `val`, NOT `const val`,
   because a `const` initializer must be a compile-time constant and
   `.trimIndent()` is a method call; the object is a singleton so the string
   is still built once. **CI-only K2 trap:** Python source-gates read the
   file as text and cannot see this, so the first Android build caught it):
   persona
   ("You are Lola, privacy-first"), both tools named with their precise
   "when to use" contract, and the answer-quality rules (answer directly
   when you can; prefer fewer tool calls; don't loop; return plain text
   when done; don't call recall for a new topic). Deliberately short — a
   27B does not need a novel — and the single source of truth (the gate
   pins its presence; the JVM test pins that it reaches the cloud as a
   `system` message).

2. **`engine/ToolCallAgent.run` (MODIFIED)** — new `history:
   List<ChatMessage> = emptyList()` param, inserted LAST (after `onEvent`)
   so every positional call site (the 9 engine tests) is untouched.
   Positioning is fixed: `system` (if any) → `history` (prior turns) →
   the current `user` prompt. A default call (no history) builds the
   EXACT pre-change messages[] shape — backward-compat is the point: the
   plain `ToolCallAgent` callers are byte-for-byte identical.

3. **`brain/BrainToolAgent.answer` (MODIFIED)** — cloud path now
   `memory.historyFor(clean)` → maps to `ChatMessage` → passes
   `system = AgentSystemPrompt.TEXT, history = history`. **Dedup guard:**
   the controller's Phase A fix `remember()`s the current user turn BEFORE
   calling `answer`, so the last retained turn usually IS the current
   prompt; `historyFor` returns all retained turns, so we
   `dropLast(1)` when the trailing turn equals `clean` — otherwise the
   prompt would appear twice in `messages[]`. (Documented on
   `ConversationMemory.historyFor` too — its old "NOT included" docstring
   was now inaccurate and is corrected.)

4. **`brain/LolaToolRegistry.kt` (MODIFIED)** — both tool schemas
   tightened: `additionalProperties: false` (was absent — open schemas
   invite the 27B to invent args) + a "when to use" description on each
   (local_answer: self-contained sub-question for the offline engine;
   recall: read retained memory for earlier-turn references). Handler
   behaviour unchanged (same runBlocking bridge, same not-ready/empty as
   RESULT).

## Invariants preserved

- **LOCAL_ONLY / privacy:** untouched — the privacy gate (Phase A) still
  short-circuits the cloud for sensitive prompts before any of this; the
  system prompt + history are only built on the cloud-ready path.
- **ANR:** untouched — still `withContext(Dispatchers.Default)` from the
  bridge; Phase B adds no blocking work to Main.
- **Backward-compat:** `ToolCallAgent.run` default call = pre-change
  shape; `BrainToolAgent` ctor unchanged; tool names/handlers unchanged.

## Verification (deterministic, 0 model calls)

- **Source gate** `lola_android_agent_quality.py` (12 checks): system-prompt
  object + both-tools+direct-rule; brain passes system + history + dedup;
  ToolCallAgent history param + `system<history<prompt` ordering; registry
  `additionalProperties` (new on this branch — clean RED anchor) +
  self-contained guidance; 3 JVM test names present. **GREEN 12/12** on the
  working tree; **RED 0/12** on the #222 base (d338987) — every check is
  genuinely absent pre-fix.
- **JVM falsification tests** (run in the Android APK job):
  - `first round carries the planner system prompt` — `seen[0]` starts with
    a `system` message naming both tools + the direct rule, and the user
    prompt is still present (not replaced).
  - `prior turns reach the cloud without duplicating the current prompt` —
    prior user/assistant turns present IN ORDER before the final user turn,
    and the current prompt appears EXACTLY once (the dedup guard).
  - `history is sent after the system message and before the prompt` —
    engine-level position proof (system, user, assistant, then prompt last)
    + no prompt duplication.
  - `default run builds the exact pre-change messages shape (no history)` —
    backward-compat: a no-system/no-history call is a single user message.
- **Triple registration:** `lola.py` `--android-agent-quality-smoke` (flag +
  handler), `lola_stack_verify.py` (`_MODULES` + `_android_agent_quality_ok`
  + `stages["android_agent_quality"]`), `toolchain-check.yml` (both path
  lists + compile list + smoke step). py_compile clean; stack-verify
  `passed: true` (agent_quality stage true, no missing modules); YAML OK;
  Code Doctor clear (0 faults); full pytest 1567 passed / 21 skipped.

## Out of scope (next slices)

- **OCR for scanned images** (behind the #221 `PdfDocumentText` seam — ML
  Kit / otmltesseract) — attachments PR already reports `OcrNeeded`
  honestly; OCR is the follow-on.
- **Tool-argument validation / richer error feedback** to the planner on a
  malformed call (the loop already retries; a friendlier error string is a
  quality nicety, not a correctness gap).
