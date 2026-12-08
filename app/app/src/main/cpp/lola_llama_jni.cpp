#include <jni.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
#include "json_object_stop.h"

#ifdef LOLA_HAS_LLAMA_CPP
#include "llama.h"
#endif

namespace {
std::mutex g_mutex;
std::mutex g_preview_mutex;
std::string g_preview;
jbyteArray utf8_bytes(JNIEnv* env, const std::string& text) {
    auto bytes = env->NewByteArray(static_cast<jsize>(text.size()));
    if (bytes && !text.empty()) env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(text.size()), reinterpret_cast<const jbyte*>(text.data()));
    return bytes;
}
std::atomic<bool> g_cancel{false};
std::atomic<int64_t> g_deadline{0};
std::atomic<int64_t> g_phase_timeout_ms{120000};
std::atomic<int> g_stage{0}, g_progress{0}, g_tokens{0};
std::atomic<int> g_prompt_tokens{0}, g_reused{0}, g_prefilled{0};
std::atomic<int64_t> g_gen_start{0};
int64_t clock_ms() { return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count(); }
bool aborted() { const auto d = g_deadline.load(); return g_cancel.load() || (d > 0 && clock_ms() >= d); }
// A cold load must not spend the entire prefill/generation allowance.
// Renew only after the previous phase completed, never reset cancellation.
void renew_phase_deadline() { g_deadline.store(clock_ms() + g_phase_timeout_ms.load()); }
const char* abort_reason() { return g_cancel.load() ? "Local inference cancelled by user" : "Local inference deadline exceeded"; }
bool load_progress(float p, void*) { g_progress.store(static_cast<int>(p*100)); return !aborted(); }
bool decode_abort(void*) { return aborted(); }
#ifdef LOLA_HAS_LLAMA_CPP
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
// Tokens in the current KV sequence. Never reuse a mismatched prefix.
std::vector<llama_token> g_cached;

void free_runtime() {
    g_cached.clear();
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
    const int32_t trained=llama_model_n_ctx_train(g_model);
    cparams.n_ctx=static_cast<uint32_t>(trained>=512 ? std::min<int32_t>(trained,context_tokens) : context_tokens);
    cparams.n_batch = static_cast<uint32_t>(std::min<jint>(256, context_tokens));
    cparams.n_ubatch = cparams.n_batch;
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

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_lola_aigentic_LocalGguf_nativeGenerate(JNIEnv* env, jobject, jbyteArray system_prompt, jbyteArray prompt, jint max_new_tokens, jfloat temperature, jboolean patch_grammar) {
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
    if (prompt == nullptr || system_prompt == nullptr) return env->NewByteArray(0);
    if (!(temperature >= 0.0f && temperature <= 1.0f)) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "Invalid sampling temperature");
        return nullptr;
    }
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model == nullptr || g_ctx == nullptr) {
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, "GGUF model is not loaded");
        return nullptr;
    }

    const jsize length = env->GetArrayLength(prompt);
    std::string text(static_cast<size_t>(length), '\0');
    if (length > 0) env->GetByteArrayRegion(prompt, 0, length, reinterpret_cast<jbyte*>(text.data()));
    const jsize system_length = env->GetArrayLength(system_prompt);
    std::string system(static_cast<size_t>(system_length), '\0');
    if (system_length > 0) env->GetByteArrayRegion(system_prompt, 0, system_length, reinterpret_cast<jbyte*>(system.data()));
    if (env->ExceptionCheck()) return nullptr;
    // Native chat APIs use C strings. Reject NUL rather than silently truncating.
    if (text.find('\0') != std::string::npos || system.find('\0') != std::string::npos) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "NUL in chat input");
        return nullptr;
    }

    if (aborted()) {
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, abort_reason());
        return nullptr;
    }
    renew_phase_deadline();
    g_stage.store(3);
    g_tokens.store(0);
    const char* tmpl = llama_model_chat_template(g_model, nullptr);
    if (tmpl == nullptr) {
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, "Model has no chat template; select an instruction GGUF");
        return nullptr;
    }
    // Prefer distinct system/user roles. Some instruction templates accept
    // only user messages; explicitly fall back without losing instructions.
    std::vector<char> formatted((system.size()+text.size())*2+1024);
    auto apply = [&](const llama_chat_message* messages, size_t count) -> int32_t {
        int32_t n=llama_chat_apply_template(tmpl,messages,count,true,formatted.data(),static_cast<int32_t>(formatted.size()));
        if(n>=static_cast<int32_t>(formatted.size())) {
            formatted.resize(static_cast<size_t>(n)+1);
            n=llama_chat_apply_template(tmpl,messages,count,true,formatted.data(),static_cast<int32_t>(formatted.size()));
        }
        return n;
    };
    llama_chat_message messages[]={{"system",system.c_str()},{"user",text.c_str()}};
    int32_t n=apply(messages,2);
    if(n<0||n>=static_cast<int32_t>(formatted.size())||
       std::string(formatted.data(),static_cast<size_t>(n)).find(system)==std::string::npos) {
        std::string combined=system+"\n"+text;
        llama_chat_message fallback={"user",combined.c_str()};
        n=apply(&fallback,1);
    }
    if(n<0||n>=static_cast<int32_t>(formatted.size())) {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),"Unsupported model chat template");
        return nullptr;
    }
    text.assign(formatted.data(),static_cast<size_t>(n));
    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    int32_t count = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, true, true);
    if (count >= 0) count = std::max<int32_t>(count, static_cast<int32_t>(text.size()) + 8);
    else count = -count;
    std::vector<llama_token> tokens(static_cast<size_t>(count));
    count = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), tokens.data(), count, true, true);
    if (count <= 0 || static_cast<uint32_t>(count + 1) >= llama_n_ctx(g_ctx)) {
        jclass ex = env->FindClass("java/lang/IllegalArgumentException");
        const auto detail = "Prompt does not fit: " + std::to_string(count) + " tokens, context=" + std::to_string(llama_n_ctx(g_ctx)) + ". Shorten input.";
        env->ThrowNew(ex, detail.c_str());
        return nullptr;
    }
    tokens.resize(static_cast<size_t>(count));
    // Reserve actual context slots using the real tokenizer, not a character estimate.
    const int32_t output_budget = std::min<int32_t>(max_new_tokens, static_cast<int32_t>(llama_n_ctx(g_ctx)) - count - 1);

    auto mem = llama_get_memory(g_ctx);
    // Always re-evaluate the final prompt token to obtain fresh logits.
    size_t reuse = 0;
    while (reuse + 1 < tokens.size() && reuse < g_cached.size() && tokens[reuse] == g_cached[reuse]) ++reuse;
    if (reuse == 0 || !llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(reuse), -1)) {
        llama_memory_clear(mem, true);
        reuse = 0;
    }
    g_cached.resize(reuse);
    g_prompt_tokens.store(count);
    g_reused.store(static_cast<int>(reuse));
    g_prefilled.store(static_cast<int>(reuse));
    auto batch = llama_batch_init(256, 0, 1);
    bool prefill_failed = false;
    for (int pos = static_cast<int>(reuse); pos < count && !aborted(); ) {
        const int len = std::min(256, count - pos);
        batch.n_tokens = len;
        for (int j = 0; j < len; ++j) {
            batch.token[j] = tokens[pos+j];
            batch.pos[j] = pos+j;
            batch.n_seq_id[j] = 1;
            batch.seq_id[j][0] = 0;
            batch.logits[j] = (pos+j == count-1);
        }
        if (llama_decode(g_ctx, batch) != 0) { prefill_failed = true; break; }
        g_cached.insert(g_cached.end(), tokens.begin()+pos, tokens.begin()+pos+len);
        pos += len;
        g_prefilled.store(pos);
    }
    llama_batch_free(batch);
    if (aborted() || prefill_failed) {
        g_cached.clear();
        llama_memory_clear(mem, true);
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, aborted() ? abort_reason() : "Failed to decode prompt");
        return nullptr;
    }

    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (patch_grammar == JNI_TRUE) {
        // Constrain syntax and exact field order; semantic source anchor still checked in Kotlin.
        const char* rules = R"gbnf(root ::= "{" ws "\"path\"" ws ":" ws string "," ws "\"before\"" ws ":" ws string "," ws "\"after\"" ws ":" ws string "}" ws
string ::= "\"" ([^"\\\x7F\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F]{4}))* "\"" ws
ws ::= [ \t\n\r]*
)gbnf";
        auto* grammar = llama_sampler_init_grammar(vocab, rules, "root");
        if (!grammar) {
            llama_sampler_free(sampler);
            env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), "Patch grammar initialization failed");
            return nullptr;
        }
        llama_sampler_chain_add(sampler, grammar);
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    renew_phase_deadline();
    g_gen_start.store(clock_ms());
    g_stage.store(4);
    std::string output;
    JsonObjectStop json_stop;
    bool decode_failed = false;
    for (int32_t i = 0; i < output_budget && !aborted(); ++i) {
        const llama_token token = llama_sampler_sample(sampler, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        // llama_sampler_sample already accepts the selected token.
        const auto piece=token_piece(vocab,token);
        std::size_t keep=piece.size();
        const bool complete=patch_grammar==JNI_TRUE && json_stop.consume(piece,keep);
        output.append(piece.data(),keep);
        { std::lock_guard<std::mutex> lock(g_preview_mutex); g_preview = output; }
        g_tokens.store(i + 1);
        // Do not decode a terminal token; cached KV remains exactly the decoded prefix.
        if(complete)break;
        llama_token next = token;
        llama_batch next_batch = llama_batch_get_one(&next, 1);
        // No need to decode the last output token if no further sampling is requested.
        if (i + 1 == output_budget) break;
        if (llama_decode(g_ctx, next_batch) != 0) { decode_failed = true; break; }
        g_cached.push_back(token);
    }
    llama_sampler_free(sampler);
    if (aborted() || decode_failed) {
        g_cached.clear();
        llama_memory_clear(mem, true);
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(ex, aborted() ? abort_reason() : "Token decode failed");
        return nullptr;
    }
    return utf8_bytes(env, output);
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
    { std::lock_guard<std::mutex> lock(g_preview_mutex); g_preview.clear(); }
    g_cancel.store(false); g_stage.store(0); g_progress.store(0); g_tokens.store(0);
    g_prompt_tokens.store(0); g_reused.store(0); g_prefilled.store(0); g_gen_start.store(0);
    g_phase_timeout_ms.store(static_cast<int64_t>(timeout) * 1000);
    renew_phase_deadline();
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
    if (aborted()) s = std::string(abort_reason()) + " | stage=" + std::to_string(g_stage.load()) + " | generated=" + std::to_string(g_tokens.load());
    else switch (g_stage.load()) {
        case 1: s = "Loading GGUF " + std::to_string(g_progress.load()) + "%"; break;
        case 2: s = "Creating inference context"; break;
        case 3: s = "Prompt " + std::to_string(g_prefilled.load()) + "/" + std::to_string(g_prompt_tokens.load()) + " tokens (cached " + std::to_string(g_reused.load()) + ")"; break;
        case 4: {
            auto ms = std::max<int64_t>(1, clock_ms() - g_gen_start.load());
            int speed10 = static_cast<int>(10000LL * g_tokens.load() / ms);
            s = "Generating " + std::to_string(g_tokens.load()) + " tokens | " + std::to_string(speed10/10) + "." + std::to_string(speed10%10) + " tok/s | cached " + std::to_string(g_reused.load());
            break;
        }
        default: s = "Preparing local request";
    }
    return env->NewStringUTF(s.c_str());
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_lola_aigentic_LocalGguf_nativePreview(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_preview_mutex);
    return utf8_bytes(env, g_preview);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_lola_aigentic_LocalGguf_nativeThreads(JNIEnv*, jobject, jint count) {
#ifdef LOLA_HAS_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_ctx || count < 1 || count > 8 || aborted()) return JNI_FALSE;
    const int n = static_cast<int>(std::min<unsigned>(static_cast<unsigned>(count), std::max(1u, std::thread::hardware_concurrency())));
    llama_set_n_threads(g_ctx, n, n);
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}
