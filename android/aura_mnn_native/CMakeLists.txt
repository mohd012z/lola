cmake_minimum_required(VERSION 3.22.1)
project(aura_mnn_native LANGUAGES C CXX)

if(NOT ANDROID)
  message(FATAL_ERROR "aura_mnn_native is an Android NDK target")
endif()
if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
  message(FATAL_ERROR "initial AURA MNN native target supports arm64-v8a only")
endif()

include(${CMAKE_CURRENT_SOURCE_DIR}/MNN_PIN.cmake)
set(AURA_MNN_SOURCE_DIR "" CACHE PATH "Path to pinned Alibaba MNN source checkout")
set(AURA_MNN_SOURCE_COMMIT "" CACHE STRING "Observed commit SHA of AURA_MNN_SOURCE_DIR")
option(AURA_MNN_ENABLE_REAL "Build the real pinned MNN CPU adapter" OFF)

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

  # Configure the pinned source as an in-tree dependency. Phase 1 intentionally
  # enables CPU diffusion only; OpenCL qualification remains a later gate.
  set(MNN_BUILD_DIFFUSION ON CACHE BOOL "" FORCE)
  set(MNN_BUILD_OPENCV ON CACHE BOOL "" FORCE)
  set(MNN_LOW_MEMORY ON CACHE BOOL "" FORCE)
  set(MNN_SUPPORT_TRANSFORMER_FUSE ON CACHE BOOL "" FORCE)
  set(MNN_OPENCL OFF CACHE BOOL "" FORCE)
  add_subdirectory(${AURA_MNN_SOURCE_DIR} ${CMAKE_BINARY_DIR}/mnn)

  add_library(aura_mnn_native SHARED src/aura_mnn_cpu_adapter.cpp)
  target_include_directories(aura_mnn_native PRIVATE
    ${AURA_MNN_SOURCE_DIR}/include
    ${AURA_MNN_SOURCE_DIR}/transformers/diffusion/engine/include)
  # MNN's exact exported diffusion target is verified by the pinned build at
  # configure/link time; do not silently fall back to the stub in real mode.
  target_link_libraries(aura_mnn_native PRIVATE MNN MNN_Diffusion)
else()
  add_library(aura_mnn_native SHARED src/aura_mnn_native_stub.cpp)
endif()

target_include_directories(aura_mnn_native PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_compile_features(aura_mnn_native PRIVATE cxx_std_17)
target_compile_options(aura_mnn_native PRIVATE -Wall -Wextra -Werror)
