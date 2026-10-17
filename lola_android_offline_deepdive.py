"""Source-level gate — offline deep-dive (Anam: "offline still rubbish").

Four root causes made on-device inference fail or answer badly, all pinned
here so none can silently regress:

1. STUB RUNTIME — CMake looked for llama.cpp at <repo>/third_party (5 levels
   up from cpp/) but every provisioner puts it at <repo>/android/third_party
   (4 up), so LOLA_HAS_LLAMA_CPP was never defined and the shipped
   liblola_llama.so was a 300 KB stub with zero llama_ symbols: every model
   load returned false. Both paths are now accepted; the APK can ALSO report
   its runtime state (nativeRuntimePackaged) so the UI warns instead of
   failing silently.
2. DEAD CATALOG — ggml-org SmolLM2 135M/360M Q8_0 resolve URLs now 401 for
   anonymous download; the catalog is a byte-verified allow-list.
3. LOOPING / TRUNCATED ANSWERS — no repeat penalty (small models looped) and
   a 128-token cap (thinking models got cut mid-answer).
4. NO CHAT TEMPLATE — instruct models were fed raw text.

Source-level (stdlib, 0 model calls); the JVM tests + real APK exercise it.
"""

from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_offline_deepdive_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    cpp = base / "android/app/src/main/cpp"
    test = base / "android/app/src/test/java/com/msa/lola"

    cmake = _read(cpp / "CMakeLists.txt")
    jni = _read(cpp / "lola_llama_jni.cpp")
    bridge = _read(main / "engine/JniGgufNativeBridge.kt")
    runtime = _read(main / "engine/GgufNativeBridge.kt")
    engine = _read(main / "engine/GgufLocalEngine.kt")
    loader = _read(main / "model/AndroidModelLoader.kt")
    dialog = _read(main / "chat/ModelDialog.kt")
    catalog = _read(main / "model/GgufModelDownloader.kt")
    engine_t = _read(test / "engine/GgufLocalEngineTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. STUB RUNTIME — the CMake path bug. The old build ONLY looked at the
    # repo-root path (5 up); the fix must ADDITIONALLY accept the CI/local
    # provision location (4 up) via the candidate loop.
    checks.append(("cmake_accepts_android_third_party",
                   "../../../../third_party/llama.cpp" in cmake
                   and "LOLA_LLAMA_CANDIDATES" in cmake
                   and "foreach(candidate IN LISTS LOLA_LLAMA_CANDIDATES)" in cmake
                   and "LOLA_HAS_LLAMA_CPP=1" in cmake
                   and "add_subdirectory" in cmake))
    # the .so reports whether it is the real build (warn, don't fail silently)
    checks.append(("runtime_packaged_flag",
                   "nativeRuntimePackaged" in jni
                   and "LOLA_HAS_LLAMA_CPP" in jni
                   and "runtimePackaged" in bridge
                   and "nativeBridgePackaged" in engine
                   and "runtimePackaged" in loader
                   and "runtimeAvailable" in dialog))

    # 2. DEAD CATALOG — the 401 ggml-org URLs are gone; the allow-list is the
    # byte-verified working set.
    checks.append(("catalog_dropped_401_repos",
                   "ggml-org/SmolLM2-135M-Instruct-gguf" not in catalog
                   and "ggml-org/SmolLM2-360M-Instruct-gguf" not in catalog
                   and "unsloth/Qwen3-0.6B-GGUF" in catalog))
    # the catalog still carries the gate's allow-list invariants (https, labels)
    checks.append(("catalog_allow_list_intact",
                   "object ModelCatalog" in catalog
                   and "ALL: List<ModelCatalogItem>" in catalog
                   and "https://" in catalog
                   and "approxSizeLabel" in catalog))

    # 3. SAMPLER — repeat penalty (loop-breaker) + the raised token budgets.
    checks.append(("sampler_repeat_penalty",
                   "llama_sampler_init_penalties" in jni
                   and "1.1f" in jni))
    checks.append(("token_budgets_raised",
                   "contextTokens: Int = 4096" in runtime
                   and "maxNewTokens: Int = 512" in runtime
                   and "512" in engine_t))

    # 4. CHAT TEMPLATE — instruct models get their fine-tuned prompt format.
    checks.append(("chat_template_applied",
                   "llama_model_chat_template" in jni
                   and "llama_chat_apply_template" in jni
                   and "apply_chat_template(" in jni
                   and "native.generate(request.prompt, runtimeConfig.maxNewTokens, system)" in engine
                   and "OFFLINE_DEFAULT_SYSTEM" in engine))

    failed = [c for c, ok in checks if not ok]
    return {
        "module": "lola_android_offline_deepdive",
        "phase": 5,
        "passed": not failed,
        "checks": [{"check": c, "ok": ok} for c, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_android_offline_deepdive_smoke(), indent=2, ensure_ascii=False))
