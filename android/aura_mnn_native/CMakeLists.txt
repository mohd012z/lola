cmake_minimum_required(VERSION 3.22.1)
project(aura_mnn_native LANGUAGES C CXX)

if(NOT ANDROID)
  message(FATAL_ERROR "aura_mnn_native is an Android NDK target")
endif()

if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
  message(FATAL_ERROR "initial AURA MNN native target supports arm64-v8a only")
endif()

add_library(aura_mnn_native SHARED src/aura_mnn_native_stub.cpp)
target_include_directories(aura_mnn_native PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_compile_features(aura_mnn_native PRIVATE cxx_std_17)
target_compile_options(aura_mnn_native PRIVATE -Wall -Wextra -Werror)

# Real MNN linkage is intentionally not guessed here. The physical-device
# integration must provide an observed compatible MNN Android package/library.
# Once supplied, link it explicitly rather than silently downloading binaries.
