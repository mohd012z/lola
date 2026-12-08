---
title: MSA AI Hub - LOLA staging
emoji: 🧠
colorFrom: gray
colorTo: green
sdk: docker
app_port: 7860
pinned: false
---

Private CPU Basic staging service. No paid inference API, no GPU upgrades, no persistent chat storage. Public Qwen GGUF files are downloaded on demand, pinned by repository revision and checked for expected size and magic. This does not replace on-device inference or permit Work uploads. Two model files remain separate; one model is loaded at a time. The smoke test generates actual tokens from both models and reports observed results. Build and runtime verification are separate. 

Android source: https://github.com/mohd012z/lola/tree/staging/lola-private-work-daily-dec08

API: GET /health, GET /v1/models, POST /v1/chat/completions (stream=false or true, OpenAI-compatible SSE), POST /smoke with {"run":true}. Private Space authentication is required from clients; no embedded token.


Streaming proposal: forwards native llama.cpp chunks; interrupted output does not emit DONE. CPU Basic, model pins, single inference lock and private storage policy unchanged. Mock contract tests do not prove real proxy streaming or model accuracy. Android staging: https://github.com/mohd012z/lola/pull/260
