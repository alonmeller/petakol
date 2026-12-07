cmake_minimum_required(VERSION 3.22)

# Always optimize: an unoptimized ggml is unusably slow on a phone.
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

project(petakol_whisper C CXX)
set(CMAKE_CXX_STANDARD 17)

set(BUILD_SHARED_LIBS      OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS   OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE            OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP            OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)

add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/whisper.cpp whisper-build)

add_library(petakol_whisper SHARED whisper_jni.cpp)
target_compile_options(petakol_whisper PRIVATE -O3 -fvisibility=hidden)
target_link_libraries(petakol_whisper PRIVATE whisper log android)
target_link_options(petakol_whisper PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections)
