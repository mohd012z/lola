#ifndef LOLA_AURA_MNN_NATIVE_H
#define LOLA_AURA_MNN_NATIVE_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define AURA_MNN_ABI_VERSION 1

/* Stable status codes across JNI/C++ boundaries. */
enum AuraMnnStatus {
    AURA_MNN_OK = 0,
    AURA_MNN_INVALID_ARGUMENT = -1,
    AURA_MNN_MODEL_LOAD_FAILED = -2,
    AURA_MNN_BACKEND_UNAVAILABLE = -3,
    AURA_MNN_INFERENCE_FAILED = -4,
    AURA_MNN_OUTPUT_FAILED = -5,
    AURA_MNN_CANCELLED = -6,
    AURA_MNN_INTERNAL_ERROR = -7
};

typedef struct AuraMnnContext AuraMnnContext;

/* Returns NULL on failure. backend must be "CPU" or "OpenCL". */
AuraMnnContext *aura_mnn_create(const char *model_path, const char *backend);

/* Returns an AuraMnnStatus. Output must be written atomically by implementation. */
int32_t aura_mnn_generate(
    AuraMnnContext *ctx,
    const char *prompt,
    const char *output_path,
    int32_t width,
    int32_t height,
    int32_t steps,
    int64_t seed);

/* Cooperative cancellation; safe to call more than once. */
void aura_mnn_cancel(AuraMnnContext *ctx);

/* Deterministic destruction; NULL is allowed. */
void aura_mnn_destroy(AuraMnnContext *ctx);

/* Static process-lifetime strings; callers must not free them. */
const char *aura_mnn_runtime_version(void);
const char *aura_mnn_backend_name(const AuraMnnContext *ctx);
int32_t aura_mnn_abi_version(void);

#ifdef __cplusplus
}
#endif

#endif /* LOLA_AURA_MNN_NATIVE_H */
