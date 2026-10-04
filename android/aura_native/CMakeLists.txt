cmake_minimum_required(VERSION 3.22.1)
project(lola_aura_mnn LANGUAGES C CXX)

add_library(lola_aura_mnn SHARED
    src/aura_mnn_native_stub.cpp
)

target_compile_features(lola_aura_mnn PRIVATE cxx_std_17)
target_include_directories(lola_aura_mnn PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_compile_options(lola_aura_mnn PRIVATE -Wall -Wextra -Werror -fvisibility=hidden)
target_compile_definitions(lola_aura_mnn PRIVATE AURA_MNN_BUILDING_LIBRARY=1)

# Real MNN linkage is intentionally not guessed here. The production Android
# build must provide/import its exact MNN target and replace the fail-closed
# stub implementation only after the dependency/version is pinned.
