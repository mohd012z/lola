#include "aura_mnn_native.h"
#include "aura_mnn_model_contract.h"

#include <MNN/Interpreter.hpp>
#include <MNN/MNNDefine.h>
#include <MNN/Tensor.hpp>

#include <algorithm>
#include <atomic>
#include <cstring>
#include <memory>
#include <new>
#include <string>
#include <vector>

struct AuraMnnContext {
    std::unique_ptr<MNN::Interpreter> interpreter;
    MNN::Session* session = nullptr;
    std::string backend;
    std::atomic<bool> cancelled{false};
};

static int32_t copy_tensor_map(
    const std::map<std::string, MNN::Tensor*>& tensors,
    AuraMnnTensorInfo *out,
    int32_t capacity) {
    const int32_t count = static_cast<int32_t>(tensors.size());
    if (out == nullptr || capacity <= 0) return count;
    int32_t index = 0;
    for (const auto& entry : tensors) {
        if (index >= capacity) break;
        auto *tensor = entry.second;
        if (tensor == nullptr) continue;
        auto& info = out[index++];
        info.name = entry.first.c_str();
        info.rank = std::min<int32_t>(tensor->dimensions(), AURA_MNN_MAX_TENSOR_RANK);
        std::fill(std::begin(info.dimensions), std::end(info.dimensions), 0);
        for (int32_t d = 0; d < info.rank; ++d) info.dimensions[d] = tensor->length(d);
        info.dimension_type = static_cast<int32_t>(tensor->getDimensionType());
        const auto type = tensor->getType();
        info.halide_code = static_cast<int32_t>(type.code);
        info.halide_bits = static_cast<int32_t>(type.bits);
        info.halide_lanes = static_cast<int32_t>(type.lanes);
    }
    return count;
}

extern "C" AuraMnnContext *aura_mnn_create(const char *model_path, const char *backend) {
    if (model_path == nullptr || backend == nullptr || model_path[0] == '\0') return nullptr;
    if (std::strcmp(backend, "CPU") != 0) return nullptr;
    auto interpreter = std::unique_ptr<MNN::Interpreter>(MNN::Interpreter::createFromFile(model_path));
    if (!interpreter) return nullptr;
    MNN::ScheduleConfig config;
    config.type = MNN_FORWARD_CPU;
    config.numThread = 4;
    auto *session = interpreter->createSession(config);
    if (session == nullptr) return nullptr;
    auto *ctx = new (std::nothrow) AuraMnnContext();
    if (ctx == nullptr) {
        interpreter->releaseSession(session);
        return nullptr;
    }
    ctx->interpreter = std::move(interpreter);
    ctx->session = session;
    ctx->backend = "CPU";
    return ctx;
}

extern "C" int32_t aura_mnn_input_count(const AuraMnnContext *ctx) {
    if (ctx == nullptr || !ctx->interpreter || ctx->session == nullptr) return AURA_MNN_INVALID_ARGUMENT;
    return static_cast<int32_t>(ctx->interpreter->getSessionInputAll(ctx->session).size());
}

extern "C" int32_t aura_mnn_output_count(const AuraMnnContext *ctx) {
    if (ctx == nullptr || !ctx->interpreter || ctx->session == nullptr) return AURA_MNN_INVALID_ARGUMENT;
    return static_cast<int32_t>(ctx->interpreter->getSessionOutputAll(ctx->session).size());
}

extern "C" int32_t aura_mnn_get_inputs(const AuraMnnContext *ctx, AuraMnnTensorInfo *out, int32_t capacity) {
    if (ctx == nullptr || !ctx->interpreter || ctx->session == nullptr || capacity < 0) return AURA_MNN_INVALID_ARGUMENT;
    return copy_tensor_map(ctx->interpreter->getSessionInputAll(ctx->session), out, capacity);
}

extern "C" int32_t aura_mnn_get_outputs(const AuraMnnContext *ctx, AuraMnnTensorInfo *out, int32_t capacity) {
    if (ctx == nullptr || !ctx->interpreter || ctx->session == nullptr || capacity < 0) return AURA_MNN_INVALID_ARGUMENT;
    return copy_tensor_map(ctx->interpreter->getSessionOutputAll(ctx->session), out, capacity);
}

extern "C" int32_t aura_mnn_generate(
    AuraMnnContext *ctx, const char *prompt, const char *output_path,
    int32_t width, int32_t height, int32_t steps, int64_t seed) {
    (void)prompt; (void)output_path; (void)width; (void)height; (void)steps; (void)seed;
    if (ctx == nullptr || ctx->interpreter == nullptr || ctx->session == nullptr) return AURA_MNN_INVALID_ARGUMENT;
    if (ctx->cancelled.load()) return AURA_MNN_CANCELLED;
    return AURA_MNN_INFERENCE_FAILED;
}

extern "C" void aura_mnn_cancel(AuraMnnContext *ctx) { if (ctx != nullptr) ctx->cancelled.store(true); }
extern "C" void aura_mnn_destroy(AuraMnnContext *ctx) {
    if (ctx == nullptr) return;
    if (ctx->interpreter != nullptr && ctx->session != nullptr) {
        ctx->interpreter->releaseSession(ctx->session);
        ctx->session = nullptr;
    }
    delete ctx;
}
extern "C" const char *aura_mnn_runtime_version(void) { return MNN_VERSION; }
extern "C" const char *aura_mnn_backend_name(const AuraMnnContext *ctx) { return ctx == nullptr ? "UNAVAILABLE" : ctx->backend.c_str(); }
extern "C" int32_t aura_mnn_abi_version(void) { return AURA_MNN_ABI_VERSION; }
