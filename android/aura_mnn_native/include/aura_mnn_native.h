#pragma once
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Canonical stable C ABI between Android/JNI glue and AURA's MNN generator.
// Positive context handles indicate success. Non-positive values are errors.
#define AURA_MNN_ABI_VERSION 1

int64_t aura_mnn_create(const char* model_path, const char* backend);
int32_t aura_mnn_generate(int64_t handle,
                          const char* prompt,
                          const char* output_path,
                          int32_t width,
                          int32_t height,
                          int32_t steps,
                          int64_t seed);
void aura_mnn_cancel(int64_t handle);
void aura_mnn_destroy(int64_t handle);
const char* aura_mnn_runtime_version(void);
int32_t aura_mnn_abi_version(void);
const char* aura_mnn_backend_name(int64_t handle);

#ifdef __cplusplus
}
#endif
