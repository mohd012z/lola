cmake_minimum_required(VERSION 3.22.1)
project(lola_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# LOLA's JNI boundary. llama.cpp is linked when its source tree is provisioned
# by CI/developer setup. Offline deep-dive (2026-10-17, Anam: "offline still
# rubbish"): the previous check looked at <repo>/third_party/llama.cpp (5
# levels up from this file) but every provisioner (CI workflows + the local
# build) puts it at <repo>/android/third_party/llama.cpp (4 up) — so
# LOLA_HAS_LLAMA_CPP was NEVER defined and the shipped liblola_llama.so was a
# 300 KB stub with zero llama_ symbols: nativeLoadModel always returned false
# and every on-device load reported "Native GGUF runtime unavailable". Both
# locations are now accepted; a missing tree still degrades to the stub
# (honest failure, unchanged for environments without the pin).
add_library(lola_llama SHARED lola_llama_jni.cpp)

find_library(log-lib log)
target_link_libraries(lola_llama PRIVATE ${log-lib})

set(LOLA_LLAMA_CANDIDATES
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/llama.cpp"   # <repo>/android/third_party (CI + local)
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../third_party/llama.cpp") # <repo>/third_party (legacy)
set(LOLA_LLAMA_DIR "")
foreach(candidate IN LISTS LOLA_LLAMA_CANDIDATES)
    if(EXISTS "${candidate}/CMakeLists.txt")
        set(LOLA_LLAMA_DIR "${candidate}")
        break()
    endif()
endforeach()
if(LOLA_LLAMA_DIR)
    message(STATUS "lola_llama: compiling pinned llama.cpp from ${LOLA_LLAMA_DIR}")
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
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
else()
    message(STATUS "lola_llama: pinned llama.cpp NOT found — building STUB runtime (offline load will fail with a typed message). Provision android/third_party/llama.cpp @ d812350 for real on-device inference.")
endif()
