# LOLA offline memory V7 — verification and integration notes

Base: 7d1cf054c7cf222895e9db0bf99d2566a690dc48. This is a staging branch, not a verified APK release.

## Changes
- CMake requires the provisioned Android llama.cpp source and fails configuration when it is absent.
- JNI prompt decoding respects llama_n_batch; redundant sampler acceptance is removed.
- LocalConversationMemory supplies bounded, controller-scoped excerpts to ordinary LOCAL_ONLY chat. Three recent and two older exchanges are retained by default; each excerpt is limited to 96 UTF-8 bytes. /compress shows older excerpts and /memory-clear clears them. No conversation history is added to AUTO, HYBRID or agent paths. This is extractive compression, not semantic summarization, exact token counting or persistent storage.
- tools/lola_language prepares explicitly approved ms/en/zh/ar/id examples, checks required metadata and duplicate prompts, and splits by source ID to reduce train/evaluation contamination. Approval and licensing are reviewer assertions; privacy, license and near-duplicate review remain necessary. Outputs are not trained weights and do not belong in source control if they contain private content.

## Host checks
- Kotlin host memory checks: 8 passed. The initial ArrayDeque compile issue was corrected by importing java.util.ArrayDeque.
- CMake fixture: 2 passed (synthetic dependency wiring, missing dependency rejection).
- Native batch repair fixture: 4 passed (simulated decoder and source transformation checks, not real inference).
- Corpus preparation: 7 Python unittest cases passed.
- The source and tests in this branch were read back and checked against their expected Git blob hashes. Controller integration, Android build, JNI linkage, actual model execution and Ghidra analysis are not verified.

From the repo root, run the committed host checks:

    kotlinc android/app/src/main/java/com/msa/lola/brain/LocalConversationMemory.kt android/host-tests/LocalConversationMemoryHostTest.kt -include-runtime -d /tmp/lola-memory.jar
    java -jar /tmp/lola-memory.jar
    cd tools/lola_language
    python -m unittest -v test_prepare_language_corpus.py

## Next gates
1. Build with the pinned llama.cpp revision; inspect ARM64 ELF dependencies and JNI exports; use Ghidra on the actual artifact. Test real model loading, prompt decoding and generation offline.
2. Apply and verify native UTF-8 conversion, cancellation, model-specific chat formatting and streaming. Prior V3–V6 prototype packages are not automatically integrated by this branch.
3. Wire SQLite session-scoped memory with transactional writes, cancellation-safe completion, deletion and migration tests; count exact tokenizer-rendered context before inference. Test concurrent requests and lifecycle recreation.
4. Keep LiteRT-LM in a separate compatibility build. The current upstream Kotlin guide documents Kotlin 2.3+ for SDK releases 0.17.0–0.18.1; LOLA currently pins Kotlin 2.0.21. Do not upgrade dependencies blindly or let model tools auto-execute.
5. Review and evaluate language examples independently per language before any optional LoRA/QLoRA training. Match adapter to base model and tokenizer. No training run, paid compute, CI dispatch or deployment is performed here.

Upstream references:
- https://github.com/ggml-org/llama.cpp/tree/d81235049384534c167caea52b85a694f6103d14
- https://github.com/google-ai-edge/LiteRT-LM/blob/main/docs/api/kotlin/getting_started.md
- https://huggingface.co/docs/peft/developer_guides/quantization

Rollback: keep main unchanged; discard or revert the staging branch changes after review. Do not force-push or merge unverified changes.
