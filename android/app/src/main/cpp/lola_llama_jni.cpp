#include <jni.h>
#include <mutex>
#include <string>

#ifdef LOLA_HAS_LLAMA_CPP
#include "llama.h"
#endif

namespace {
std::mutex g_mutex;
#ifdef LOLA_HAS_LLAMA_CPP
llama_model* g_model = nullptr;
#endif
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeLoadModel(
        JNIEnv* env, jobject, jstring path) {
    if (path == nullptr) return JNI_FALSE;
#ifndef LOLA_HAS_LLAMA_CPP
    return JNI_FALSE;
#else
    const char* raw = env->GetStringUTFChars(path, nullptr);
    if (raw == nullptr) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    llama_model_params params = llama_model_default_params();
    g_model = llama_model_load_from_file(raw, params);
    env->ReleaseStringUTFChars(path, raw);
    return g_model != nullptr ? JNI_TRUE : JNI_FALSE;
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeGenerate(
        JNIEnv* env, jobject, jstring prompt) {
#ifndef LOLA_HAS_LLAMA_CPP
    jclass ex = env->FindClass("java/lang/IllegalStateException");
    env->ThrowNew(ex, "llama.cpp runtime is not packaged");
    return nullptr;
#else
    // Model loading is wired first. Tokenization/context/decoder integration is
    // the next gate; fail closed instead of returning fabricated inference.
    jclass ex = env->FindClass("java/lang/UnsupportedOperationException");
    env->ThrowNew(ex, "llama.cpp generation pipeline is not connected yet");
    return nullptr;
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_msa_lola_engine_JniGgufNativeBridge_nativeUnload(
        JNIEnv*, jobject) {
#ifdef LOLA_HAS_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
#endif
}
