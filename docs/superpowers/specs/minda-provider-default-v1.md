# Minda Default Cloud-Provider Prefill — v1

Follow-up to **P42** (Android provider factory + real injection) and the
**2026-10-14 gap analysis** of lola's AI layer against the team's self-hosted
Minda endpoint (audited live: OpenAI-compatible, Qwen 27B FP8 via vLLM 0.26 +
LiteLLM 1.97, 512K input context, verified `/v1/chat/completions` + `/v1/models`).

## What this closes

P42 gave lola a fully wired cloud-injection path (config repo + Keystore secrets
+ factory + router + state machine + privacy policy) but the settings screen
prefilled the **paid** default — `https://api.openai.com/v1` + `gpt-4o-mini`. So a
fresh install pointed its cloud fallback at OpenAI, while the team already runs a
free, self-hosted, OpenAI-compatible 27B endpoint one config away.

This phase makes **Minda the default prefill**. That is the single highest-ROI
change from the gap analysis: zero transport rewrites (Minda is OpenAI-compatible),
it moves the default off a paid API, and it swaps a toy for a real model for any
cloud call the user does make.

## Invariant preserved (the load-bearing fact)

In lola's architecture a cloud provider is **only injected after the user
explicitly Saves an enabled config with a non-blank token** (`ProviderFactory`
skip policy: disabled / blank-token / non-https ⇒ `null`). Changing the prefill
changes what the form *shows on first open* — **not** what the app ships or sends.
A misconfigured app still degrades to local, never to a dead cloud call. So this
is a UX/cost default, not an injection-semantics change: `LOCAL_ONLY` privacy,
`PrivacyClassifier` LocalPreferred, and the `ProviderState` machine are all
untouched.

## Files

| File | Lines | Change |
|------|-------|--------|
| `main/.../cloud/MindaProviderDefaults.kt` | 14 | **New.** Single source of truth for the Minda defaults: `ID="minda"`, `BASE_URL="https://minda.cyberaman.my/v1"`, `MODEL="llm_model_fp8"`. |
| `main/.../settings/LolaProviderSettingsScreen.kt` | +2/-3 | Prefill `id`/`baseUrl`/`model` read `MindaProviderDefaults.*` instead of the OpenAI literals. Save/test/remove flow unchanged. |
| `lola_android_minda_defaults.py` | 100 | **New** source-level gate (11 checks, stdlib, 0 model calls). |
| `tests/test_lola_android_minda_defaults.py` | 92 | **New** pytest (real-tree pass + 3 synthetic falsifications, 0 model calls). |
| `lola.py` | +10 | `--android-minda-defaults-smoke` flag + handler (third registration point). |
| `lola_stack_verify.py` | +10 | `_MODULES` + `_android_minda_defaults_ok()` stage (third registration point). |
| `.github/workflows/toolchain-check.yml` | +4 | New module in **both** path lists + the compile list + the smoke step (third registration point). |

## Why Minda is the right default

- **Free to the team** — self-hosted on Cyberaman MY GPUs; no per-call charge
  (LiteLLM cost-tracking is internal accounting only).
- **100× the local brain** — 27B FP8 vs the on-device 0.5B `qwen2.5-coder`.
- **OpenAI-compatible** — the existing `OpenAiCompatibleProvider` posts to
  `<base>/chat/completions` and parses `choices[0].message.content`; Minda returns
  exactly that shape (verified with a real curl this session). No Kotlin transport
  change required.
- **Larger context headroom** — 512K input tokens vs lola's current 128 KiB body
  cap (the cap is a separate, later improvement; it does not block the default).
- **Privacy** — prompts stay on the team's own server, consistent with the
  LocalPreferred / LOCAL_ONLY stance; the user can still edit the base URL to
  anywhere else.

## Evidence

Command outputs captured on the working tree (branch cut from `origin/main`
`80be2bd`, 2026-10-14):

- **RED** — gate run against an archive of the *pre-change* `origin/main` tree:
  `passed: False`, 10 of 11 checks `false` (only the two "Save flow intact" checks
  true, as expected — they guard unchanged code). Proves the gate detects the
  weakness it exists for.
- **GREEN** — `python3 lola_android_minda_defaults.py` → `passed: true`, 11/11
  checks `ok`, `model_calls: 0`.
- **pytest** — full suite green with the new module; the new test file adds
  4 tests (real-tree pass, synthetic pass, missing-object fails, old-OpenAI-default
  fails). Recorded count in the PR body.
- **CLI smoke** — `python lola.py --android-minda-defaults-smoke` → `passed: true`.
- **stack-verify** — `python lola.py --stack-verify` includes
  `android_minda_defaults: true`.
- **workflow YAML** — the file parses; the new module appears in both `on.push`
  and `on.pull_request` path lists, the compile list, and a dedicated smoke step.
- **live endpoint** — Minda `/v1/models` lists `llm_model_fp8` (max_input_tokens
  524288); a real `llm_model_fp8` chat completion returned
  `system_fingerprint: vllm-0.26.0-tp2-*` (2026-10-14).

## Scope left out (deliberate, next phase)

Multi-turn `messages[]` (lola still sends prompt+system as one user message), SSE
streaming, tool/function calling, the 128 KiB body-cap raise, vision, embeddings,
and `ConversationMemory` DataStore persistence are all in the gap analysis but
each is a larger change; this PR does only the default-swap so it lands clean and
reversible.

## Merge authority

Merge/close is **Fatah's call**. Requested by Anam.
