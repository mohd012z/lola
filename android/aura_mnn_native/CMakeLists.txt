cmake_minimum_required(VERSION 3.22.1)
project(aura_mnn_native LANGUAGES C CXX)

if(NOT ANDROID)
  message(FATAL_ERROR "aura_mnn_native is an Android NDK target")
endif()

if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
  message(FATAL_ERROR "initial AURA MNN native target supports arm64-v8a only")
endif()

include(${CMAKE_CURRENT_SOURCE_DIR}/MNN_PIN.cmake)

# Dependency acquisition is intentionally outside this build. A caller must
# provide a checkout and its observed revision; LOLA never silently fetches it.
set(AURA_MNN_SOURCE_DIR "" CACHE PATH "Path to pinned Alibaba MNN source checkout")
set(AURA_MNN_SOURCE_COMMIT "" CACHE STRING "Observed commit SHA of AURA_MNN_SOURCE_DIR")
option(AURA_MNN_ENABLE_REAL "Build the real pinned MNN adapter instead of the fail-closed ABI stub" OFF)

if(AURA_MNN_ENABLE_REAL)
  if(NOT AURA_MNN_SOURCE_DIR)
    message(FATAL_ERROR "AURA_MNN_ENABLE_REAL requires AURA_MNN_SOURCE_DIR")
  endif()
  if(NOT EXISTS "${AURA_MNN_SOURCE_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "AURA_MNN_SOURCE_DIR does not look like an MNN source checkout")
  endif()
  if(NOT AURA_MNN_SOURCE_COMMIT STREQUAL AURA_MNN_GIT_COMMIT)
    message(FATAL_ERROR "MNN source revision does not match the audited AURA pin")
  endif()
  message(FATAL_ERROR "real MNN adapter is not implemented yet; refusing to build a misleading native target")
endif()

add_library(aura_mnn_native SHARED src/aura_mnn_native_stub.cpp)
target_include_directories(aura_mnn_native PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_compile_features(aura_mnn_native PRIVATE cxx_std_17)
target_compile_options(aura_mnn_native PRIVATE -Wall -Wextra -Werror)

# Default remains the fail-closed ABI stub. A separately reviewed adapter will
# replace this source only after its exact MNN API/build contract is verified.
