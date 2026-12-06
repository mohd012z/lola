# LOLA Aigentic AUTO Free Provider mode (0.2.12)

Target: app/ Android WebView APK, applicationId com.lola.aigentic. Not android/ (com.msa.lola).

Open Plugins > AUTO Free AI providers. Tap each provider, enter your own API key in the native Android dialog, confirm free account/zero-price model and consent to sending chat/work content. Cloudflare also requires the account ID. Then tap Enable /auto or send /auto in chat. AUTO globally overrides manual per-session bindings until Manual mode or an explicit manual provider is selected. Existing manual configuration and histories are retained.

| Provider | Model | Registration |
| --- | --- | --- |
| Groq | openai/gpt-oss-20b | https://console.groq.com/keys |
| Gemini | gemini-3.1-flash-lite | https://aistudio.google.com/apikey |
| Cloudflare | @cf/meta/llama-3.1-8b-instruct-awq | https://dash.cloudflare.com/ |
| OpenRouter | openrouter/free | https://openrouter.ai/keys |

The first three use account-level free tiers, not inherently zero-price model IDs. Keep billing disabled; the APK cannot independently verify billing tier. OpenRouter uses only its explicitly free router. No key issuance, token scraping, quota bypass, billing changes or automatic paid model fallback. Existing manual mode is not cost restricted. Optional trials and other paid/uncertain providers are intentionally excluded.

New AUTO credentials use Android Keystore AES-GCM and are separate from legacy manual keys. The legacy provider store still uses private files; it is not migrated in this change. The fixed catalog is validated by unit tests; model availability and free account entitlements require live checks. Text inference only. AUTO uses bounded output and per-process cooldown after typed HTTP errors, including Retry-After seconds when available. It reports last route and configured slots; it does not claim authoritative remaining daily quotas. No actual local GGUF inference engine is added to this Aigentic APK in this change; the separate com.msa.lola bridge PR is not included. No live deployment.

CI: Android APK build workflow, app unit tests, assembleDebug and APK artifact. Verify app install/upgrade, all four provider credentials, one successful test request per provider, invalid key/rate limit fallback, manual session restoration, and app restart. Do not send private files to cloud providers without explicit consent.
