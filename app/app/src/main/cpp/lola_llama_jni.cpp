#include <jni.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#ifdef LOLA_HAS_LLAMA_CPP
#include "llama.h"
#endif

namespace {
std::mutex g_mutex;
std::atomic<bool> g_cancel{false};
std::atomic<int64_t> g_deadline{0};
std::atomic<int> g_stage{0}, g_progress{0}, g_tokens{0};
int64_t clock_ms() { return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count(); }
bool aborted() { const auto d = g_deadline.load(); return g_cancel.load() || (d > 0 && clock_ms() >= d); }
bool load_progress(float p, void*) { g_progress.store(static_cast<int>(p*100)); return !aborted(); }
bool decode_abort(void*) { return aborted(); }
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
#endif
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_lola_aigentic_LocalGguf_nativeLoadModel(JNIEnv* env, jobject, jstring path, jint threads, jint context_tokens) {
    if (path == nullptr || threads < 1 || threads > 16 || context_tokens < 512 || context_tokens > 32768) return JNI_FALSE;
#ifndef LOLA_HAS_LLAMA_CPP
    return JNI_FALSE;
#else
    const char* raw = env->GetStringUTFChars(path, nullptr);
    if (raw == nullptr) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (aborted()) { env->ReleaseStringUTFChars(path, raw); return JNI_FALSE; }
    g_stage.store(1);
    free_runtime();
    llama_backend_init();
    llama_model_params mparams = llama_model_default_params();
    mparams.progress_callback = load_progress;
    mparams.progress_callback_user_data = nullptr;
    g_model = llama_model_load_from_file(raw, mparams);
    env->ReleaseStringUTFChars(path, raw);
    if (g_model == nullptr || aborted()) { free_runtime(); return JNI_FALSE; }
    g_stage.store(2);
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(context_tokens);
    cparams.n_batch = static_cast<uint32_t>(context_tokens);
    const unsigned hw = std::max(1u, std::thread::hardware_concurrency());
    cparams.n_threads = static_cast<int32_t>(std::min<unsigned>(static_cast<unsigned>(threads), hw));
    cparams.n_threads_batch = cparams.n_threads;
    cparams.abort_callback = decode_abort;
    cparams.abort_callback_data = nullptr;
    g_ctx = llama_init_from_model(g_model, cparams);
    if (g_ctx == nullptr || aborted()) {
        free_runtime();
        return JNI_FALSE;
    }
    return JNI_TRUE;
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_lola_aigentic_LocalGguf_nativeGenerate(JNIEnv* env, jobject, jstring prompt, jint max_new_tokens) {
#ifndef LOLA_HAS_LLAMA_CPP
    jclass ex = env->FindClass("java/lang/IllegalStateException");
    env->ThrowNew(ex, "llama.cpp runtime is not packaged");
    return nullptr;
#else
    if (max_new_tokens < 1 || max_new_tokens > 2048) {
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
    std::string text(raw);
    env->ReleaseStringUTFChars(prompt, raw);

    g_stage.store(3);
    g_tokens.store(0);
    const char* tmpl = llama_model_chat_template(g_model, nullptr);
    if (tmpl == nullptr) {
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, "Model has no chat template; select an instruction GGUF");
        return nullptr;
    }
    llama_chat_message msg = {"user", text.c_str()};
    std::vector<char> formatted(text.size() * 2 + 1024);
    int32_t n = llama_chat_apply_template(tmpl, &msg, 1, true, formatted.data(), static_cast<int32_t>(formatted.size()));
    if (n >= static_cast<int32_t>(formatted.size())) {
        formatted.resize(static_cast<size_t>(n) + 1);
        n = llama_chat_apply_template(tmpl, &msg, 1, true, formatted.data(), static_cast<int32_t>(formatted.size()));
    }
    if (n < 0 || n >= static_cast<int32_t>(formatted.size())) {
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, "Unsupported model chat template");
        return nullptr;
    }
    text.assign(formatted.data(), static_cast<size_t>(n));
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
    if (aborted() || llama_decode(g_ctx, batch) != 0) {
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, aborted() ? "Local inference cancelled or timed out" : "Failed to decode prompt");
        return nullptr;
    }

    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    g_stage.store(4);
    std::string output;
    bool decode_failed = false;
    for (int32_t i = 0; i < max_new_tokens && !aborted(); ++i) {
        const llama_token token = llama_sampler_sample(sampler, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        llama_sampler_accept(sampler, token);
        output += token_piece(vocab, token);
        g_tokens.store(i + 1);
        llama_token next = token;
        llama_batch next_batch = llama_batch_get_one(&next, 1);
        if (llama_decode(g_ctx, next_batch) != 0) { decode_failed = true; break; }
    }
    llama_sampler_free(sampler);
    if (aborted() || decode_failed) {
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, aborted() ? "Local inference cancelled or timed out" : "Token decode failed");
        return nullptr;
    }
    return env->NewStringUTF(output.c_str());
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_lola_aigentic_LocalGguf_nativeUnload(JNIEnv*, jobject) {
#ifdef LOLA_HAS_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    free_runtime();
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_lola_aigentic_LocalGguf_nativeBegin(JNIEnv*, jobject, jint timeout) {
    g_cancel.store(false); g_stage.store(0); g_progress.store(0); g_tokens.store(0);
    g_deadline.store(clock_ms() + static_cast<int64_t>(timeout) * 1000);
}
extern "C" JNIEXPORT void JNICALL
Java_com_lola_aigentic_LocalGguf_nativeCancel(JNIEnv*, jobject) { g_cancel.store(true); }
extern "C" JNIEXPORT jboolean JNICALL
Java_com_lola_aigentic_LocalGguf_nativeAborted(JNIEnv*, jobject) { return aborted() ? JNI_TRUE : JNI_FALSE; }
extern "C" JNIEXPORT void JNICALL
Java_com_lola_aigentic_LocalGguf_nativeEnd(JNIEnv*, jobject) { g_deadline.store(0); g_stage.store(0); }
extern "C" JNIEXPORT jstring JNICALL
Java_com_lola_aigentic_LocalGguf_nativeStatus(JNIEnv* env, jobject) {
    std::string s;
    if (aborted()) s = "Stopping local inference (cooperative)";
    else switch (g_stage.load()) {
        case 1: s = "Loading GGUF " + std::to_string(g_progress.load()) + "%"; break;
        case 2: s = "Creating inference context"; break;
        case 3: s = "Processing prompt"; break;
        case 4: s = "Generating: " + std::to_string(g_tokens.load()) + " tokens"; break;
        default: s = "Preparing local request";
    }
    return env->NewStringUTF(s.c_str());
}
