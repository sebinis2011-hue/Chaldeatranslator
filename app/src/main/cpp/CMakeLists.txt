cmake_minimum_required(VERSION 3.22.1)
project(chaldea-llama LANGUAGES C CXX)

include(FetchContent)

# Pin llama.cpp to an immutable upstream commit for reproducible native builds.
FetchContent_Declare(
    llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG ee3a81919c06e80d264a0d5ce3b5df6e5f49d722
    GIT_SHALLOW FALSE
)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_METAL OFF CACHE BOOL "" FORCE)
set(GGML_CUDA OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
    # Without this ggml is built for plain armv8-a and quantized inference is
    # several times slower. LlamaCppEngine rejects CPUs that lack dotprod.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif()

FetchContent_MakeAvailable(llama_cpp)

add_library(chaldea-llama SHARED chaldea_llama.cpp)
target_compile_features(chaldea-llama PRIVATE cxx_std_17)
target_compile_options(chaldea-llama PRIVATE -O3 -fvisibility=hidden)
target_link_options(chaldea-llama PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
target_include_directories(chaldea-llama PRIVATE
    ${llama_cpp_SOURCE_DIR}/include
    ${llama_cpp_SOURCE_DIR}/ggml/include
)
find_library(log-lib log)
target_link_libraries(chaldea-llama PRIVATE llama ${log-lib})
