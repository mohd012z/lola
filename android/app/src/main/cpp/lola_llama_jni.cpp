#include <jni.h>
#include <algorithm>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
#include <android/log.h>
#include <cstdint>
#include <atomic>
#include <chrono>

#ifndef LOLA_HAS_LLAMA_CPP
#error Real llama.cpp runtime is mandatory
#endif
#include "llama.h"

namespace {
std::mutex g_mutex;
std::mutex g_preview_mutex;
std::string g_preview;
std::atomic<bool> g_cancel{false};
std::atomic<int64_t> g_deadline{0};
std::atomic<int> g_stage{0}, g_tokens{0};
int64_t now_ms() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}
bool aborted() {
    const auto deadline = g_deadline.load();
    return g_cancel.load() || (deadline > 0 && now_ms() >= deadline);
}
bool abort_decode(void*) { return aborted(); }
const char* abort_message() {
    return g_cancel.load() ? "Generation stopped" : "Local generation timed out";
}
jbyteArray bytes(JNIEnv* env, const std::string& s) {
    auto out = env->NewByteArray(static_cast<jsize>(s.size()));
    if (out && !s.empty()) env->SetByteArrayRegion(out, 0, static_cast<jsize>(s.size()),
        reinterpret_cast<const jbyte*>(s.data()));
    return out;
}
void fail(JNIEnv* env, const char* message) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}
std::mutex g_error_mutex;
std::string g_load_error;
void runtime_log(ggml_log_level level, const char* text, void*) {
    if (text == nullptr) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        std::lock_guard<std::mutex> guard(g_error_mutex);
        g_load_error.append(text);
        if (g_load_error.size() > 2048) g_load_error.erase(0, g_load_error.size() - 2048);
    }
    if (level == GGML_LOG_LEVEL_ERROR || level == GGML_LOG_LEVEL_WARN)
        __android_log_write(level == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_WARN, "LOLA-GGUF", text);
}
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
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeLoadModel(JNIEnv* env, jobject, jstring path, jint threads, jint context_tokens) {
    if (path == nullptr || threads < 1 || threads > 16 || context_tokens < 512 || context_tokens > 32768) return JNI_FALSE;
#ifndef LOLA_HAS_LLAMA_CPP
    return JNI_FALSE;
#else
    const char* raw = env->GetStringUTFChars(path, nullptr);
    if (raw == nullptr) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(g_mutex);
    free_runtime();
    { std::lock_guard<std::mutex> guard(g_error_mutex); g_load_error.clear(); }
    llama_log_set(runtime_log, nullptr);
    llama_backend_init();
    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    // Retain pinned llama.cpp default parameters; do not assume optional struct fields.
    g_model = llama_model_load_from_file(raw, mparams);
    env->ReleaseStringUTFChars(path, raw);
    if (g_model == nullptr) {
        std::lock_guard<std::mutex> guard(g_error_mutex);
        g_load_error = "Model loader rejected GGUF: " + g_load_error;
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(context_tokens);
    cparams.n_batch = static_cast<uint32_t>(std::min<jint>(256, context_tokens));
    cparams.n_ubatch = cparams.n_batch;
    const unsigned hw = std::max(1u, std::thread::hardware_concurrency());
    cparams.n_threads = static_cast<int32_t>(std::min<unsigned>(static_cast<unsigned>(threads), hw));
    cparams.n_threads_batch = cparams.n_threads;
    cparams.abort_callback = abort_decode;
    cparams.abort_callback_data = nullptr;
    g_ctx = llama_init_from_model(g_model, cparams);
    if (g_ctx == nullptr) {
        { std::lock_guard<std::mutex> guard(g_error_mutex); g_load_error = "Context allocation failed: " + g_load_error; }
        free_runtime();
        return JNI_FALSE;
    }
    return JNI_TRUE;
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeBegin(JNIEnv*, jobject, jint timeout_ms) {
    { std::lock_guard<std::mutex> lock(g_preview_mutex); g_preview.clear(); }
    g_cancel.store(false);
    g_tokens.store(0);
    g_stage.store(1);
    g_deadline.store(now_ms() + timeout_ms);
}
extern "C" JNIEXPORT void JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeCancel(JNIEnv*, jobject) {
    g_cancel.store(true);
}
extern "C" JNIEXPORT void JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeEnd(JNIEnv*, jobject) {
    g_deadline.store(0);
    g_stage.store(0);
    g_cancel.store(false);
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativePreview(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_preview_mutex);
    return bytes(env, g_preview);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeTokenCount(JNIEnv*, jobject) {
    return g_tokens.load();
}
extern "C" JNIEXPORT jint JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeStage(JNIEnv*, jobject) {
    return g_stage.load();
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeGenerate(JNIEnv* env, jobject, jbyteArray prompt, jint max_new_tokens) {
    if (!prompt || max_new_tokens < 1 || max_new_tokens > 2048) {
        fail(env, "Invalid prompt or output budget"); return nullptr;
    }
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) { fail(env, "GGUF model not loaded"); return nullptr; }
    if (aborted()) { fail(env, abort_message()); return nullptr; }
    const jsize size = env->GetArrayLength(prompt);
    std::string text(static_cast<size_t>(size), '\0');
    if (size) env->GetByteArrayRegion(prompt, 0, size, reinterpret_cast<jbyte*>(text.data()));
    if (env->ExceptionCheck()) return nullptr;
    if (text.find('\0') != std::string::npos) { fail(env, "Invalid NUL in prompt"); return nullptr; }
    const char* tmpl = llama_model_chat_template(g_model, nullptr);
    if (tmpl) {
        llama_chat_message message = {"user", text.c_str()};
        std::vector<char> formatted(text.size() * 2 + 1024);
        int32_t n = llama_chat_apply_template(tmpl, &message, 1, true, formatted.data(), static_cast<int32_t>(formatted.size()));
        if (n >= static_cast<int32_t>(formatted.size())) {
            formatted.resize(static_cast<size_t>(n) + 1);
            n = llama_chat_apply_template(tmpl, &message, 1, true, formatted.data(), static_cast<int32_t>(formatted.size()));
        }
        if (n < 0 || n >= static_cast<int32_t>(formatted.size())) {
            fail(env, "Unsupported model chat template"); return nullptr;
        }
        text.assign(formatted.data(), static_cast<size_t>(n));
    }
    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    int32_t count = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, tmpl == nullptr, true);
    count = count < 0 ? -count : std::max<int32_t>(count, static_cast<int32_t>(text.size()) + 8);
    std::vector<llama_token> tokens(static_cast<size_t>(count));
    count = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), tokens.data(), count, tmpl == nullptr, true);
    if (count <= 0 || static_cast<uint32_t>(count + 1) >= llama_n_ctx(g_ctx)) {
        fail(env, "Prompt exceeds local context; shorten the message"); return nullptr;
    }
    tokens.resize(static_cast<size_t>(count));
    const int32_t budget = std::min<int32_t>(max_new_tokens, static_cast<int32_t>(llama_n_ctx(g_ctx)) - count - 1);
    llama_memory_clear(llama_get_memory(g_ctx), true);
    g_stage.store(2);
    const int32_t chunk = std::min<int32_t>(128, static_cast<int32_t>(llama_n_batch(g_ctx)));
    for (int32_t pos=0; pos<count; pos+=chunk) {
        if (aborted()) { fail(env, abort_message()); return nullptr; }
        auto batch = llama_batch_get_one(tokens.data()+pos, std::min(chunk,count-pos));
        if (llama_decode(g_ctx,batch)!=0) { fail(env, aborted()?abort_message():"Prompt decode failed"); return nullptr; }
    }
    auto* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!sampler) { fail(env,"Sampler initialization failed"); return nullptr; }
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    g_stage.store(3);
    std::string output;
    bool decode_failed = false;
    for (int32_t i=0; i<budget && !aborted(); ++i) {
        const auto token = llama_sampler_sample(sampler,g_ctx,-1);
        if (llama_vocab_is_eog(vocab,token)) break;
        output += token_piece(vocab,token);
        { std::lock_guard<std::mutex> preview_lock(g_preview_mutex); g_preview=output; }
        g_tokens.store(i+1);
        if (i+1==budget) break;
        llama_token next=token;
        auto batch=llama_batch_get_one(&next,1);
        if (llama_decode(g_ctx,batch)!=0) { decode_failed=true; break; }
    }
    llama_sampler_free(sampler);
    if (aborted() || decode_failed) {
        llama_memory_clear(llama_get_memory(g_ctx),true);
        fail(env,aborted()?abort_message():"Token decode failed"); return nullptr;
    }
    if (output.empty()) { fail(env,"Model generated no text"); return nullptr; }
    return bytes(env,output);
}

extern "C" JNIEXPORT void JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeUnload(JNIEnv*, jobject) {
#ifdef LOLA_HAS_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    free_runtime();
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeLastError(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> guard(g_error_mutex);
    // JNI modified UTF-8 is not arbitrary UTF-8; diagnostics use ASCII safely.
    std::string safe = g_load_error;
    for (char& c : safe) if (static_cast<unsigned char>(c) >= 128 || c == '\0') c = '?';
    return env->NewStringUTF(safe.c_str());
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeRuntimeLinked(JNIEnv*, jobject) {
    return llama_max_devices() > 0 ? JNI_TRUE : JNI_FALSE;
}
