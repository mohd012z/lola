#include "aura_mnn_native.h"

#include <atomic>
#include <cstring>
#include <new>
#include <string>

struct AuraMnnContext {
    std::string model_path;
    std::string backend;
    std::atomic<bool> cancelled{false};
};

extern "C" AuraMnnContext *aura_mnn_create(const char *model_path, const char *backend) {
    if (model_path == nullptr || backend == nullptr || model_path[0] == '\0') return nullptr;
    if (std::strcmp(backend, "CPU") != 0 && std::strcmp(backend, "OpenCL") != 0) return nullptr;
    // Fail closed until the pinned MNN implementation is linked. Returning a
    // context here would falsely imply that model loading/backend init worked.
    return nullptr;
}

extern "C" int32_t aura_mnn_generate(
    AuraMnnContext *ctx, const char *prompt, const char *output_path,
    int32_t width, int32_t height, int32_t steps, int64_t seed) {
    (void)prompt; (void)output_path; (void)width; (void)height; (void)steps; (void)seed;
    if (ctx == nullptr) return AURA_MNN_INVALID_ARGUMENT;
    if (ctx->cancelled.load()) return AURA_MNN_CANCELLED;
    return AURA_MNN_INFERENCE_FAILED;
}

extern "C" void aura_mnn_cancel(AuraMnnContext *ctx) {
    if (ctx != nullptr) ctx->cancelled.store(true);
}

extern "C" void aura_mnn_destroy(AuraMnnContext *ctx) {
    delete ctx;
}

extern "C" const char *aura_mnn_runtime_version(void) {
    return "unlinked-mnn";
}

extern "C" const char *aura_mnn_backend_name(const AuraMnnContext *ctx) {
    return ctx == nullptr ? "UNAVAILABLE" : ctx->backend.c_str();
}

extern "C" int32_t aura_mnn_abi_version(void) {
    return AURA_MNN_ABI_VERSION;
}
