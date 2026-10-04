#include "aura_mnn_native.h"

// Fail-closed buildable ABI stub. This proves symbol/build shape only.
// It must never be treated as MNN inference evidence.
extern "C" int64_t aura_mnn_create(const char*, const char*) { return -1001; }
extern "C" int32_t aura_mnn_generate(int64_t, const char*, const char*, int32_t, int32_t, int32_t, int64_t) { return -1002; }
extern "C" void aura_mnn_cancel(int64_t) {}
extern "C" void aura_mnn_destroy(int64_t) {}
extern "C" const char* aura_mnn_runtime_version(void) { return "unlinked-mnn"; }
extern "C" int32_t aura_mnn_abi_version(void) { return AURA_MNN_ABI_VERSION; }
extern "C" const char* aura_mnn_backend_name(int64_t) { return "UNAVAILABLE"; }
