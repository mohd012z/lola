#include "aura_mnn_native.h"
#include "aura_mnn_adapter_contract.h"

#include <MNN/MNNForwardType.h>
#include <diffusion/diffusion.hpp>

#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>

namespace {
using MNN::DIFFUSION::Diffusion;
using MNN::DIFFUSION::DiffusionModelType;

struct AuraContext {
    std::unique_ptr<Diffusion> diffusion;
    std::atomic<bool> cancel_requested{false};
    std::mutex cancel_mutex;
    bool generation_active = false;
    std::mutex run_mutex;
};

std::mutex g_registry_mutex;
std::unordered_map<int64_t, std::shared_ptr<AuraContext>> g_registry;
std::atomic<int64_t> g_next_handle{1};

std::shared_ptr<AuraContext> lookup(int64_t handle) {
    std::lock_guard<std::mutex> lock(g_registry_mutex);
    const auto it = g_registry.find(handle);
    return it == g_registry.end() ? nullptr : it->second;
}

int memory_mode_from_env() {
    // Phase 1 keeps native configuration deterministic. Manifest/runtime wiring
    // can expose this explicitly after CPU correctness is proven.
    return AURA_MNN_MEMORY_BALANCED;
}
}  // namespace

extern "C" int64_t aura_mnn_create(const char* model_path, const char* backend) {
    if (!model_path || !*model_path || !backend) return AURA_MNN_ERR_INVALID_ARGUMENT;
    if (std::string(backend) != "CPU") return AURA_MNN_ERR_UNSUPPORTED_BACKEND;

    auto ctx = std::make_shared<AuraContext>();
    auto raw = Diffusion::createDiffusion(
        model_path,
        DiffusionModelType::STABLE_DIFFUSION_1_5,
        MNN_FORWARD_CPU,
        memory_mode_from_env());
    if (!raw) return AURA_MNN_ERR_LOAD_FAILED;
    ctx->diffusion.reset(raw);
    if (!ctx->diffusion->load()) return AURA_MNN_ERR_LOAD_FAILED;

    const int64_t handle = g_next_handle.fetch_add(1);
    if (handle <= 0) return AURA_MNN_ERR_LOAD_FAILED;
    std::lock_guard<std::mutex> lock(g_registry_mutex);
    g_registry.emplace(handle, std::move(ctx));
    return handle;
}

extern "C" int32_t aura_mnn_generate(int64_t handle,
                                       const char* prompt,
                                       const char* output_path,
                                       int32_t width,
                                       int32_t height,
                                       int32_t steps,
                                       int64_t seed) {
    if (!prompt || !*prompt || !output_path || !*output_path || steps <= 0)
        return AURA_MNN_ERR_INVALID_ARGUMENT;
    if (width != AURA_MNN_SD15_WIDTH || height != AURA_MNN_SD15_HEIGHT)
        return AURA_MNN_ERR_UNSUPPORTED_DIMENSIONS;

    auto ctx = lookup(handle);
    if (!ctx) return AURA_MNN_ERR_CONTEXT_NOT_FOUND;
    std::lock_guard<std::mutex> run_lock(ctx->run_mutex);

    {
        std::lock_guard<std::mutex> cancel_lock(ctx->cancel_mutex);
        ctx->cancel_requested.store(false);
        ctx->generation_active = true;
    }

    const bool ok = ctx->diffusion->run(
        prompt, output_path, steps, static_cast<int>(seed),
        [ctx](int) { return !ctx->cancel_requested.load(); });

    bool cancelled = false;
    {
        std::lock_guard<std::mutex> cancel_lock(ctx->cancel_mutex);
        cancelled = ctx->cancel_requested.exchange(false);
        ctx->generation_active = false;
    }
    if (cancelled) return AURA_MNN_ERR_CANCEL_REQUESTED;
    return ok ? AURA_MNN_OK : AURA_MNN_ERR_RUN_FAILED;
}

extern "C" void aura_mnn_cancel(int64_t handle) {
    auto ctx = lookup(handle);
    if (!ctx) return;
    std::lock_guard<std::mutex> cancel_lock(ctx->cancel_mutex);
    if (ctx->generation_active) ctx->cancel_requested.store(true);
}

extern "C" void aura_mnn_destroy(int64_t handle) {
    std::shared_ptr<AuraContext> removed;
    {
        std::lock_guard<std::mutex> lock(g_registry_mutex);
        const auto it = g_registry.find(handle);
        if (it == g_registry.end()) return;
        removed = std::move(it->second);
        g_registry.erase(it);
    }
    {
        std::lock_guard<std::mutex> cancel_lock(removed->cancel_mutex);
        if (removed->generation_active) removed->cancel_requested.store(true);
    }
    std::lock_guard<std::mutex> run_lock(removed->run_mutex);
    {
        std::lock_guard<std::mutex> cancel_lock(removed->cancel_mutex);
        removed->generation_active = false;
        removed->cancel_requested.store(false);
    }
    removed->diffusion.reset();
}

extern "C" const char* aura_mnn_runtime_version(void) {
    return "MNN-3.6.1-d407447ed56c4121a11ccbd266dc184ca1ead0c2";
}

extern "C" int32_t aura_mnn_abi_version(void) {
    return AURA_MNN_ABI_VERSION;
}

extern "C" const char* aura_mnn_backend_name(int64_t handle) {
    return lookup(handle) ? "CPU" : "UNAVAILABLE";
}
