# AURA native runtime dependency contract.
# Verified upstream release: alibaba/MNN 3.6.1 (July 2026).
set(AURA_MNN_VERSION "3.6.1")
set(AURA_MNN_GIT_TAG "3.6.1")

# The Android qualification baseline starts CPU-only. OpenCL remains an
# explicit later qualification path rather than silently changing backend.
set(AURA_MNN_ENABLE_OPENCL OFF)
set(AURA_MNN_ANDROID_ABI "arm64-v8a")
set(AURA_MNN_ANDROID_PLATFORM "android-24")
