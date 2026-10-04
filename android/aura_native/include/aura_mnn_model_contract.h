#ifndef LOLA_AURA_MNN_MODEL_CONTRACT_H
#define LOLA_AURA_MNN_MODEL_CONTRACT_H

#include <stdint.h>
#include "aura_mnn_native.h"

#ifdef __cplusplus
extern "C" {
#endif

#define AURA_MNN_MAX_TENSOR_RANK 8

typedef struct AuraMnnTensorInfo {
    const char *name;
    int32_t rank;
    int32_t dimensions[AURA_MNN_MAX_TENSOR_RANK];
    int32_t dimension_type;
    int32_t halide_code;
    int32_t halide_bits;
    int32_t halide_lanes;
} AuraMnnTensorInfo;

/* Read-only discovery. Returned count may exceed capacity; caller can query
 * with out=NULL/capacity=0 first. Names remain owned by the context. */
int32_t aura_mnn_input_count(const AuraMnnContext *ctx);
int32_t aura_mnn_output_count(const AuraMnnContext *ctx);
int32_t aura_mnn_get_inputs(const AuraMnnContext *ctx, AuraMnnTensorInfo *out, int32_t capacity);
int32_t aura_mnn_get_outputs(const AuraMnnContext *ctx, AuraMnnTensorInfo *out, int32_t capacity);

#ifdef __cplusplus
}
#endif

#endif
