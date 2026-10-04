#include "aura_mnn_native.h"

#include <MNN/Interpreter.hpp>
#include <MNN/MNNDefine.h>

#include <atomic>
#include <cstring>
#include <memory>
#include <new>
#include <string>

struct AuraMnnContext {
    std::unique_ptr<MNN::Interpreter> interpreter;
    MNN::Session* session = nullptr;
    std::string backend;
    std::atomic<bool> cancelled{false};
};

extern "C" AuraMnnContext *aura_mnn_create(const char *model_path, const char *backend) {
    if (model_path == nullptr || backend == nullptr || model_path[0] == '\0') return nullptr;
    // Phase-1 qualification is deliberately CPU-only. Do not silently fall back
    // from an unqualified backend because that would corrupt evidence identity.
    if (std::strcmp(backend, "CPU") != 0) return nullptr;

    auto interpreter = std::unique_ptr<MNN::Interpreter>(MNN::Interpreter::createFromFile(model_path));
    if (!interpreter) return nullptr;

    MNN::ScheduleConfig config;
    config.type = MNN_FORWARD_CPU;
    config.numThread = 4;

    auto *session = interpreter->createSession(config);
    if (session == nullptr) return nullptr;

    auto *ctx = new (std::nothrow) AuraMnnContext();
    if (ctx == nullptr) return nullptr;
    ctx->interpreter = std::move(interpreter);
    ctx->session = session;
    ctx->backend = "CPU";
    return ctx;
}

extern "C" int32_t aura_mnn_generate(
    AuraMnnContext *ctx, const char *prompt, const char *output_path,
    int32_t width, int32_t height, int32_t steps, int64_t seed) {
    (void)prompt; (void)output_path; (void)width; (void)height; (void)steps; (void)seed;
    if (ctx == nullptr || ctx->interpreter == nullptr || ctx->session == nullptr) {
        return AURA_MNN_INVALID_ARGUMENT;
    }
    if (ctx->cancelled.load()) return AURA_MNN_CANCELLED;
    // Session/model loading is now real. Diffusion tensor orchestration is a
    // separate gate and remains fail-closed until its exact model I/O contract
    // is verified.
    return AURA_MNN_INFERENCE_FAILED;
}

extern "C" void aura_mnn_cancel(AuraMnnContext *ctx) {
    if (ctx != nullptr) ctx->cancelled.store(true);
}

extern "C" void aura_mnn_destroy(AuraMnnContext *ctx) {
    if (ctx == nullptr) return;
    if (ctx->interpreter != nullptr && ctx->session != nullptr) {
        ctx->interpreter->releaseSession(ctx->session);
        ctx->session = nullptr;
    }
    delete ctx;
}

extern "C" const char *aura_mnn_runtime_version(void) {
    return MNN_VERSION;
}

extern "C" const char *aura_mnn_backend_name(const AuraMnnContext *ctx) {
    return ctx == nullptr ? "UNAVAILABLE" : ctx->backend.c_str();
}

extern "C" int32_t aura_mnn_abi_version(void) {
    return AURA_MNN_ABI_VERSION;
}
