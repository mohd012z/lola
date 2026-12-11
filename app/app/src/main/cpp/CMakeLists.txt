cmake_minimum_required(VERSION 3.22.1)
project(lola_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Debug APK is our real-device staging build: retain debug symbols but optimize inference kernels.
# No architecture-specific ISA assumption; keep baseline ARM64/x86_64 compatibility.
set(CMAKE_C_FLAGS_DEBUG "${CMAKE_C_FLAGS_DEBUG} -O3")
set(CMAKE_CXX_FLAGS_DEBUG "${CMAKE_CXX_FLAGS_DEBUG} -O3")

# LOLA's JNI boundary. llama.cpp is linked when its source tree is provisioned
# at android/third_party/llama.cpp by CI/developer setup.
add_library(lola_llama SHARED lola_llama_jni.cpp)

find_library(log-lib log)
target_link_libraries(lola_llama PRIVATE ${log-lib})

set(LOLA_LLAMA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/llama.cpp")
if(NOT EXISTS "${LOLA_LLAMA_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "Pinned llama.cpp source missing: ${LOLA_LLAMA_DIR}")
endif()
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
if(EXISTS "${LOLA_LLAMA_DIR}/CMakeLists.txt")
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    option(LOLA_EXPERIMENTAL_KLEIDIAI "Opt-in ARM64 optimized kernel build" OFF)
    if(LOLA_EXPERIMENTAL_KLEIDIAI AND ANDROID_ABI STREQUAL "arm64-v8a")
        set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
    else()
        set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
    endif()
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    add_subdirectory("${LOLA_LLAMA_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama")
    target_compile_definitions(lola_llama PRIVATE LOLA_HAS_LLAMA_CPP=1)
    target_link_libraries(lola_llama PRIVATE llama)
    target_include_directories(lola_llama PRIVATE "${LOLA_LLAMA_DIR}/include")
endif()
