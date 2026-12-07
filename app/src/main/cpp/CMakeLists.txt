# Builds libsongwhisper.so: whisper.cpp (the third_party/whisper.cpp git submodule, compiled in
# statically) plus the small JNI wrapper the app calls -- see WhisperNative.kt.
cmake_minimum_required(VERSION 3.22.1)
project(songwhisper C CXX)

set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/whisper.cpp)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)   # cross-compiling: don't probe the build PC's CPU
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)   # ggml's own thread pool; avoids shipping libomp
if (ANDROID_ABI STREQUAL "arm64-v8a")
    # dotprod/fp16 roughly double whisper's speed; every 64-bit ARM phone/tablet core from the
    # last several years (Cortex-A55/A75 and later) has them.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif()

add_subdirectory(${WHISPER_DIR} whisper-build)

add_library(songwhisper SHARED songwhisper.cpp)
target_link_libraries(songwhisper PRIVATE whisper android log)
