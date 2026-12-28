cmake_minimum_required(VERSION 3.22.1)

project(nova_whisper_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)

# Configure whisper.cpp / ggml cleanly for Android NDK cross-compilation.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_CUDA OFF CACHE BOOL "" FORCE)
set(GGML_METAL OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_SDL2 OFF CACHE BOOL "" FORCE)

# Prefer a pre-cloned whisper.cpp directory when passed via -DWHISPER_CPP_SOURCE_DIR=...
# (used by CI cache and offline builds). Otherwise fetch official ggml-org/whisper.cpp v1.9.6.
set(WHISPER_CPP_SOURCE_DIR "" CACHE PATH "Optional local path to ggml-org/whisper.cpp checkout")

if(WHISPER_CPP_SOURCE_DIR AND EXISTS "${WHISPER_CPP_SOURCE_DIR}/CMakeLists.txt")
    message(STATUS "NOVA DUB: Using local whisper.cpp at ${WHISPER_CPP_SOURCE_DIR}")
    set(WHISPER_SRC_DIR "${WHISPER_CPP_SOURCE_DIR}")
else()
    include(FetchContent)
    message(STATUS "NOVA DUB: Fetching ggml-org/whisper.cpp v1.9.6 via FetchContent")
    FetchContent_Declare(
        whisper_cpp
        GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
        GIT_TAG v1.9.6
        GIT_SHALLOW TRUE
    )
    FetchContent_Populate(whisper_cpp)
    set(WHISPER_SRC_DIR "${whisper_cpp_SOURCE_DIR}")
endif()

add_subdirectory("${WHISPER_SRC_DIR}" "${CMAKE_BINARY_DIR}/whisper_build")

add_library(nova_whisper SHARED nova_whisper_jni.cpp)

target_include_directories(
    nova_whisper
    PRIVATE
    "${WHISPER_SRC_DIR}/include"
    "${WHISPER_SRC_DIR}/ggml/include"
)

find_library(LOG_LIB log)

target_link_libraries(
    nova_whisper
    PRIVATE
    whisper
    ggml
    ${LOG_LIB}
    android
)

if(${ANDROID_ABI} STREQUAL "arm64-v8a")
    target_compile_options(nova_whisper PRIVATE -O3 -ffast-math)
elseif(${ANDROID_ABI} STREQUAL "armeabi-v7a")
    target_compile_options(nova_whisper PRIVATE -O3)
endif()
