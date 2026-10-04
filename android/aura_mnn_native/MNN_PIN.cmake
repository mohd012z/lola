# Auditable MNN source pin for AURA Android native integration.
# This file records identity only; it does not download dependencies.
set(AURA_MNN_VERSION "3.6.1")
set(AURA_MNN_GIT_COMMIT "d407447ed56c4121a11ccbd266dc184ca1ead0c2")
set(AURA_MNN_REPOSITORY "https://github.com/alibaba/MNN.git")

# Required capabilities for the initial Android diffusion qualification lane.
set(AURA_MNN_REQUIRED_OPTIONS
    MNN_LOW_MEMORY=ON
    MNN_BUILD_DIFFUSION=ON
    MNN_BUILD_LLM=ON
    MNN_IMGCODECS=ON
    MNN_OPENCL=ON
    MNN_SEP_BUILD=OFF
    MNN_SUPPORT_TRANSFORMER_FUSE=ON
)
