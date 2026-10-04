#pragma once
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Adapter policy deliberately mirrors the verified MNN Diffusion factory.
typedef enum AuraMNNBackend {
    AURA_MNN_BACKEND_CPU = 0,
    AURA_MNN_BACKEND_OPENCL = 1
} AuraMNNBackend;

typedef enum AuraMNNMemoryMode {
    AURA_MNN_MEMORY_SAVING = 0,
    AURA_MNN_MEMORY_FAST = 1,
    AURA_MNN_MEMORY_BALANCED = 2
} AuraMNNMemoryMode;

typedef enum AuraMNNStatus {
    AURA_MNN_OK = 0,
    AURA_MNN_ERR_INVALID_ARGUMENT = -1101,
    AURA_MNN_ERR_UNSUPPORTED_BACKEND = -1102,
    AURA_MNN_ERR_UNSUPPORTED_DIMENSIONS = -1103,
    AURA_MNN_ERR_CONTEXT_NOT_FOUND = -1104,
    AURA_MNN_ERR_CONTEXT_CLOSED = -1105,
    AURA_MNN_ERR_LOAD_FAILED = -1106,
    AURA_MNN_ERR_RUN_FAILED = -1107,
    AURA_MNN_ERR_CANCEL_REQUESTED = -1108
} AuraMNNStatus;

// Phase-1 SD1.5 uses the verified simple Diffusion::run API. Width/height are
// therefore constrained to the qualified native model resolution rather than
// silently claimed as arbitrary native generation dimensions.
#define AURA_MNN_SD15_WIDTH 512
#define AURA_MNN_SD15_HEIGHT 512

#ifdef __cplusplus
}
#endif
