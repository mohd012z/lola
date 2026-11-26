cmake_minimum_required(VERSION 3.22.1)
project(lola_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# LOLA's JNI boundary. llama.cpp is linked when its source tree is provisioned
# at android/third_party/llama.cpp by CI/developer setup.
add_library(lola_llama SHARED lola_llama_jni.cpp)

find_library(log-lib log)
target_link_libraries(lola_llama PRIVATE ${log-lib})

option(LOLA_REQUIRE_LLAMA "Fail rather than build a stub JNI library" OFF)
# Four parents reach android/, matching the CI checkout location.
set(LOLA_LLAMA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/llama.cpp")
if(EXISTS "${LOLA_LLAMA_DIR}/CMakeLists.txt")
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    add_subdirectory("${LOLA_LLAMA_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama")
    if(NOT TARGET llama)
        message(FATAL_ERROR "Provisioned llama.cpp does not define target llama")
    endif()
    target_compile_definitions(lola_llama PRIVATE LOLA_HAS_LLAMA_CPP=1)
    target_link_libraries(lola_llama PRIVATE llama)
    target_include_directories(lola_llama PRIVATE "${LOLA_LLAMA_DIR}/include")
    message(STATUS "LOLA native inference: llama.cpp linked")
elseif(LOLA_REQUIRE_LLAMA)
    message(FATAL_ERROR "LOLA native inference required; provision android/third_party/llama.cpp")
else()
    message(WARNING "LOLA native inference unavailable: building explicit stub JNI library")
endif()
