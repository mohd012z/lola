#pragma once
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Stable C ABI between Android/JNI glue and the MNN implementation.
// Positive context handles indicate success. Non-positive values are errors.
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

#ifdef __cplusplus
}
#endif
