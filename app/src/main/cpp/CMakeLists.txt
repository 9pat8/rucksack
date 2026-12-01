cmake_minimum_required(VERSION 3.22)
project("rucksack_ai" LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_SYSTEM_ARCH "ARM")
    set(GGML_CPU_KLEIDIAI ON)
    set(GGML_OPENMP ON)
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(GGML_SYSTEM_ARCH "x86")
    set(GGML_CPU_KLEIDIAI OFF)
    set(GGML_OPENMP OFF)
endif()

# llama.cpp-Quellcode (fester Stand, siehe README)
set(LLAMA_SRC ${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp)
# Bildverarbeitung (libmtmd) mitbauen
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
add_subdirectory(${LLAMA_SRC} build-llama)

add_library(rucksack_ai SHARED engine.cpp jni.cpp)
target_compile_options(rucksack_ai PRIVATE -Wno-deprecated-declarations)
target_include_directories(rucksack_ai PRIVATE
        ${LLAMA_SRC}/include
        ${LLAMA_SRC}/common
        ${LLAMA_SRC}/ggml/include
        ${LLAMA_SRC}/tools/mtmd)
target_link_libraries(rucksack_ai llama llama-common mtmd android log)
