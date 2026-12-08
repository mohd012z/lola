cmake_minimum_required(VERSION 3.22.1)
project(lola_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# LOLA's JNI boundary. llama.cpp is linked when its source tree is provisioned
# at android/third_party/llama.cpp by CI/developer setup.
add_library(lola_llama SHARED lola_llama_jni.cpp)

find_library(log-lib log)
target_link_libraries(lola_llama PRIVATE ${log-lib})

set(LOLA_LLAMA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/llama.cpp")
if(NOT EXISTS "${LOLA_LLAMA_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "Required llama.cpp source missing: ${LOLA_LLAMA_DIR}; stub APK prohibited")
endif()
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
if(EXISTS "${LOLA_LLAMA_DIR}/CMakeLists.txt")
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    add_subdirectory("${LOLA_LLAMA_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama")
    target_compile_definitions(lola_llama PRIVATE LOLA_HAS_LLAMA_CPP=1)
    # AGP builds a Debug APK for staging, but inference kernels still need
    # optimization. Keep debug symbols and portable ABI; no unsafe CPU flags.
    foreach(runtime_target lola_llama llama ggml ggml-base ggml-cpu)
        if(TARGET ${runtime_target})
            get_target_property(runtime_type ${runtime_target} TYPE)
            if(NOT runtime_type STREQUAL "INTERFACE_LIBRARY")
                target_compile_options(${runtime_target} PRIVATE $<$<CONFIG:Debug>:-O2>)
            endif()
        endif()
    endforeach()
    target_link_libraries(lola_llama PRIVATE llama)
    target_include_directories(lola_llama PRIVATE "${LOLA_LLAMA_DIR}/include")
endif()
