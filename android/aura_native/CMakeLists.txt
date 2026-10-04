cmake_minimum_required(VERSION 3.22.1)
project(lola_aura_mnn LANGUAGES C CXX)

include(${CMAKE_CURRENT_SOURCE_DIR}/MNN_VERSION.cmake)

option(AURA_MNN_LINK_REAL_RUNTIME "Build against the pinned real MNN runtime" OFF)

if(AURA_MNN_LINK_REAL_RUNTIME)
    # Fail closed: the Android parent build must expose the exact pinned MNN
    # package/targets. We do not fetch an unverified moving branch at build time.
    find_package(MNN ${AURA_MNN_VERSION} EXACT CONFIG REQUIRED)
    set(AURA_MNN_SOURCE src/aura_mnn_native.cpp)
else()
    set(AURA_MNN_SOURCE src/aura_mnn_native_stub.cpp)
endif()

add_library(lola_aura_mnn SHARED ${AURA_MNN_SOURCE})

target_compile_features(lola_aura_mnn PRIVATE cxx_std_17)
target_include_directories(lola_aura_mnn PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_compile_options(lola_aura_mnn PRIVATE -Wall -Wextra -Werror -fvisibility=hidden)
target_compile_definitions(lola_aura_mnn PRIVATE
    AURA_MNN_BUILDING_LIBRARY=1
    AURA_MNN_VERSION_STRING="${AURA_MNN_VERSION}"
)

if(AURA_MNN_LINK_REAL_RUNTIME)
    # MNN's upstream CMake uses MNN and MNN_Express library targets. Keep the
    # dependency explicit so a missing/incompatible package fails at configure.
    target_link_libraries(lola_aura_mnn PRIVATE MNN MNN_Express)
endif()
