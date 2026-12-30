cmake_minimum_required(VERSION 3.22)
project(xilon_llama LANGUAGES C CXX)
include(FetchContent)

# Force maximum native optimization (-O3 + hardware SIMD) even for Android Debug APKs
set(CMAKE_BUILD_TYPE "Release" CACHE STRING "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_CCACHE OFF CACHE BOOL "" FORCE)

# Optional Vulkan GPU compute backend (enabled automatically if Vulkan-Hpp + host shader compiler are present)
option(XILON_ENABLE_VULKAN "Enable ggml Vulkan GPU compute backend when toolchain supports it" OFF)
if (XILON_ENABLE_VULKAN)
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
endif()

# Keep GGML_CPU_ARM_ARCH empty so llama.cpp's host clang -dM probe (which omits --target) succeeds cleanly,
# and compile arm64-v8a with universal -march=armv8-a (NEON baseline) so ARMv8.0/8.1 phones never crash with SIGILL.
set(GGML_CPU_ARM_ARCH "" CACHE STRING "" FORCE)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    add_compile_options(-O3 -DNDEBUG -funroll-loops -march=armv8-a)
else()
    add_compile_options(-O3 -DNDEBUG)
endif()

FetchContent_Declare(llama GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git GIT_TAG b5046 GIT_SHALLOW TRUE)
FetchContent_MakeAvailable(llama)

# Compile local Multimodal Vision (CLIP + LLaVA / SmolVLM / Qwen2-VL / Gemma 3 mmproj) directly into xilon_llama
add_library(xilon_llama SHARED
    bridge.cpp
    ${llama_SOURCE_DIR}/examples/llava/clip.cpp
    ${llama_SOURCE_DIR}/examples/llava/llava.cpp
)
target_include_directories(xilon_llama PRIVATE
    ${llama_SOURCE_DIR}/examples/llava
    ${llama_SOURCE_DIR}/common
)
target_compile_features(xilon_llama PRIVATE cxx_std_17)
target_compile_definitions(xilon_llama PRIVATE LLAVA_LOG_OFF)
target_compile_options(xilon_llama PRIVATE -O3 -DNDEBUG -Wno-cast-qual)
target_link_libraries(xilon_llama PRIVATE llama ggml dl)
