cmake_minimum_required(VERSION 3.22)

set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

project(petakol_llama C CXX)
set(CMAKE_CXX_STANDARD 17)

set(BUILD_SHARED_LIBS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES  OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP       OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL         OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL            OFF CACHE BOOL "" FORCE)
set(LLAMA_ALL_WARNINGS    OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE           OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP           OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)

add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp llama-build)

add_library(petakol_llama SHARED llama_jni.cpp)
target_compile_options(petakol_llama PRIVATE -O3 -fvisibility=hidden -Wno-deprecated-declarations)
target_link_libraries(petakol_llama PRIVATE llama log android)
target_link_options(petakol_llama PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections)
