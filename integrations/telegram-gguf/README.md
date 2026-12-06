# LOLA Telegram GGUF bridge — staging V1

**Not deployed.** This is the newer Android app (android/, com.msa.lola), not the legacy app/ WebView runtime. It uses the existing GgufLocalEngine and JNI runtime. There is no paid AI fallback, no Telegram token in the APK, no change to existing webhook or chat data.

## Device and gateway setup

1. Build the android/ APK and confirm a real GGUF model loads and generates in local chat.
2. Review the separate staging Worker in this directory. Use Workers Free only; do not enable billing. Configure two distinct randomly generated URL-safe secrets of at least 32 characters: DEVICE_SECRET and BOT_SECRET. Never commit or log these. Deploy only after explicit staging approval.
3. On the device, open LOLA, load the model, tap Telegram GGUF, enter the staging wss:// endpoint ending in /device and the DEVICE_SECRET, then Connect. The secret is session-only. Stop or leaving the Activity disconnects the bridge.
4. The existing AI_MSA webhook handler must be updated separately to authenticate Telegram user IDs, accept only explicit local-inference requests, and use the BOT_SECRET to submit and poll jobs. Do not replace the live webhook during testing. Only reply to the originating authorized chat.

## Gateway protocol

- GET /health with BOT_SECRET: connected socket status (not model readiness).
- POST /jobs with BOT_SECRET and JSON {"job_id":"unique-bot-update-id","prompt":"Hello"}: 202 dispatched, 200 duplicate, 409 busy, 503 offline, 429 bounded capacity.
- GET /jobs/{job_id} with BOT_SECRET: running, ok, error, unavailable, busy; text returned only when finished. Poll with bounded backoff; stop at terminal state.
- GET /device WebSocket upgrade with DEVICE_SECRET: phone transport. Only one socket. No credentials in URLs.
- The bot must scope job IDs to its own authorized updates, reject unauthorized chats, handle failures without billing, and split Telegram replies at its message-size limit.
- Gateway keeps at most 32 short-lived records, with a 3-minute job deadline and 15-minute retention. No prompt persistence or automatic external actions. Only one active job; no offline backlog in V1.

## Verification

Run node --test integrations/telegram-gguf/worker.test.mjs from repo root. Android unit tests and APK build are covered by the existing Android APK PR workflow. A real device smoke test must load a GGUF, connect, submit one unique job, confirm a local result, test duplicate/invalid tokens, disconnect and ensure 503. Keep the phone screen/activity open. A connection does not prove model readiness.

## Limitations

Foreground-only opt-in; no 24/7 service, streaming, automatic reconnect, persistent Telegram conversation memory, remote tools, file access or cloud fallback. Native inference is blocking and cannot be stopped mid-token; Stop closes the transport and suppresses late replies. Local model configuration controls context and output length. Runtime inference can fail if input exceeds the model context. No external Telegram messages are sent by this gateway. Neither a passing build nor mock gateway tests proves live Telegram/device integration.
