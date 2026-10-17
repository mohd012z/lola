#include <jni.h>
#include <algorithm>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#ifdef LOLA_HAS_LLAMA_CPP
#include "llama.h"
#endif

namespace {
std::mutex g_mutex;
#ifdef LOLA_HAS_LLAMA_CPP
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;

void free_runtime() {
    if (g_ctx != nullptr) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

std::string token_piece(const llama_vocab* vocab, llama_token token) {
    std::vector<char> buf(64);
    int32_t n = llama_token_to_piece(vocab, token, buf.data(), static_cast<int32_t>(buf.size()), 0, true);
    if (n < 0) {
        buf.resize(static_cast<size_t>(-n));
        n = llama_token_to_piece(vocab, token, buf.data(), static_cast<int32_t>(buf.size()), 0, true);
    }
    return n > 0 ? std::string(buf.data(), static_cast<size_t>(n)) : std::string();
}

// Offline deep-dive (2026-10-17): instruct models (Qwen/Llama/SmolLM2-Instruct)
// are FINE-TUNED on their chat template. Feeding them the raw
// "system\n\nuser" text works but degrades quality (my baked llama-cli runs:
// with template -> a clean, correct, structured answer; raw -> rambling).
// llama_model_chat_template() returns the model's built-in template
// (nullptr when absent -> fall back to the raw text, unchanged).
std::string apply_chat_template(const llama_model* model,
                                const std::string& system,
                                const std::string& prompt) {
    const char* tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl == nullptr || tmpl[0] == '\0') return "";

    // struct llama_chat_message is { role, content } (in that order). The C API
    // wants a CONTIGUOUS array (it takes &chat[i]), not an array of pointers.
    llama_chat_message msgs[2];
    int32_t n_msg = 0;
    if (!system.empty()) {
        msgs[n_msg] = { "system", system.c_str() };
        n_msg++;
    }
    msgs[n_msg] = { "user", prompt.c_str() };
    n_msg++;

    std::string out;
    // Two calls: size the buffer (len 0) then fill it.
    int32_t need = llama_chat_apply_template(tmpl, msgs, static_cast<size_t>(n_msg), true, nullptr, 0);
    if (need <= 0) return "";
    out.resize(static_cast<size_t>(need) + 1);
    int32_t got = llama_chat_apply_template(tmpl, msgs, static_cast<size_t>(n_msg), true, out.data(), static_cast<int32_t>(out.size()));
    return got > 0 ? std::string(out.data(), static_cast<size_t>(got)) : std::string();
}
#endif
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeLoadModel(JNIEnv* env, jobject, jstring path, jint threads, jint context_tokens) {
    if (path == nullptr || threads < 1 || threads > 16 || context_tokens < 512 || context_tokens > 32768) return JNI_FALSE;
#ifndef LOLA_HAS_LLAMA_CPP
    return JNI_FALSE;
#else
    const char* raw = env->GetStringUTFChars(path, nullptr);
    if (raw == nullptr) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(g_mutex);
    free_runtime();
    llama_backend_init();
    llama_model_params mparams = llama_model_default_params();
    g_model = llama_model_load_from_file(raw, mparams);
    env->ReleaseStringUTFChars(path, raw);
    if (g_model == nullptr) return JNI_FALSE;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(context_tokens);
    cparams.n_batch = static_cast<uint32_t>(std::min<jint>(512, context_tokens));
    const unsigned hw = std::max(1u, std::thread::hardware_concurrency());
    cparams.n_threads = static_cast<int32_t>(std::min<unsigned>(static_cast<unsigned>(threads), hw));
    cparams.n_threads_batch = cparams.n_threads;
    g_ctx = llama_init_from_model(g_model, cparams);
    if (g_ctx == nullptr) {
        free_runtime();
        return JNI_FALSE;
    }
    return JNI_TRUE;
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeGenerate(JNIEnv* env, jobject, jstring prompt, jint max_new_tokens, jstring system) {
#ifndef LOLA_HAS_LLAMA_CPP
    jclass ex = env->FindClass("java/lang/IllegalStateException");
    env->ThrowNew(ex, "llama.cpp runtime is not packaged");
    return nullptr;
#else
    if (max_new_tokens < 1 || max_new_tokens > 8192) {
        jclass ex = env->FindClass("java/lang/IllegalArgumentException");
        env->ThrowNew(ex, "Invalid max token budget");
        return nullptr;
    }
    if (prompt == nullptr) return env->NewStringUTF("");
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model == nullptr || g_ctx == nullptr) {
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, "GGUF model is not loaded");
        return nullptr;
    }

    const char* raw = env->GetStringUTFChars(prompt, nullptr);
    if (raw == nullptr) return nullptr;
    std::string prompt_str(raw);
    env->ReleaseStringUTFChars(prompt, raw);
    std::string system_str;
    if (system != nullptr) {
        const char* sraw = env->GetStringUTFChars(system, nullptr);
        if (sraw != nullptr) {
            system_str.assign(sraw);
            env->ReleaseStringUTFChars(system, sraw);
        }
    }

    // Offline deep-dive: apply the model's chat template (instruct models are
    // fine-tuned on it). Falls back to "system\n\nprompt" (the pre-change
    // behaviour) when the model ships no template.
    std::string text = apply_chat_template(g_model, system_str, prompt_str);
    if (text.empty()) {
        text = system_str.empty() ? prompt_str
             : system_str + "\n\n" + prompt_str;
    }

    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    int32_t count = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, true, true);
    if (count >= 0) count = std::max<int32_t>(count, static_cast<int32_t>(text.size()) + 8);
    else count = -count;
    std::vector<llama_token> tokens(static_cast<size_t>(count));
    count = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), tokens.data(), count, true, true);
    if (count <= 0 || static_cast<uint32_t>(count + max_new_tokens) >= llama_n_ctx(g_ctx)) {
        jclass ex = env->FindClass("java/lang/IllegalArgumentException");
        env->ThrowNew(ex, "Prompt is empty or exceeds local context budget");
        return nullptr;
    }
    tokens.resize(static_cast<size_t>(count));

    llama_memory_clear(llama_get_memory(g_ctx), true);
    llama_batch batch = llama_batch_get_one(tokens.data(), count);
    if (llama_decode(g_ctx, batch) != 0) {
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, "Failed to decode prompt");
        return nullptr;
    }

    // Offline deep-dive (2026-10-17): small (<1B) instruct models LOOP without
    // a repeat penalty — the baked llama-cli runs (n=512, top-k 40, top-p 0.95,
    // temp 0.7, NO penalty) produced repeated boilerplate. The 0.6.0 sampler API
    // is llama_sampler_init_penalties(n_vocab, last_n, repeat, freq, present);
    // the header note says apply it AFTER top-k/top-p. repeat 1.1 over the last
    // 64 tokens is the standard loop-breaker and keeps fluent output.
    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    for (int32_t i = 0; i < max_new_tokens; ++i) {
        const llama_token token = llama_sampler_sample(sampler, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        llama_sampler_accept(sampler, token);
        output += token_piece(vocab, token);
        llama_token next = token;
        llama_batch next_batch = llama_batch_get_one(&next, 1);
        if (llama_decode(g_ctx, next_batch) != 0) break;
    }
    llama_sampler_free(sampler);
    return env->NewStringUTF(output.c_str());
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeUnload(JNIEnv*, jobject) {
#ifdef LOLA_HAS_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    free_runtime();
#endif
}

// true only when this .so was compiled WITH the pinned llama.cpp tree
// (the stub build returns false: loads fine, every loadModel fails).
extern "C" JNIEXPORT jboolean JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeRuntimePackaged(JNIEnv*, jobject) {
#ifdef LOLA_HAS_LLAMA_CPP
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}
