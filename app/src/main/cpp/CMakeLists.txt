cmake_minimum_required(VERSION 3.22.1)
project(usbaudio CXX)

add_library(usbaudio SHARED usbaudio.cpp phonedirect.cpp dsd.cpp hidirect.cpp)
target_compile_options(usbaudio PRIVATE -O2 -Wall)
# The DSD filter loops: vectorised (float sums may be reordered; that only changes rounding).
set_source_files_properties(dsd.cpp PROPERTIES COMPILE_FLAGS "-O3 -ffast-math")
target_link_libraries(usbaudio log aaudio dl)

# Word play: hears where the words of a song are really sung (whisper.cpp, MIT). Only for 64-bit phones; the app checks that the processor has what it needs.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    enable_language(C)
    set(G ears/w/ggml)
    file(GLOB GGML ${G}/src/*.c ${G}/src/*.cpp ${G}/src/ggml-cpu/*.c ${G}/src/ggml-cpu/*.cpp ${G}/src/ggml-cpu/tiled/*.cpp ${G}/src/ggml-cpu/arch/arm/quants.c ${G}/src/ggml-cpu/arch/arm/repack.cpp)
    add_library(ears SHARED ears/jni.cpp ears/ears.cpp ears/split.cpp ${GGML})
    set_source_files_properties(ears/split.cpp PROPERTIES COMPILE_FLAGS "-O3 -ffast-math")
    set_target_properties(ears PROPERTIES CXX_STANDARD 17 C_STANDARD 11 C_VISIBILITY_PRESET hidden CXX_VISIBILITY_PRESET hidden)
    target_include_directories(ears PRIVATE ears ears/w/include ${G}/include ${G}/src ${G}/src/ggml-cpu)
    target_compile_definitions(ears PRIVATE NDEBUG _GNU_SOURCE GGML_USE_CPU GGML_USE_CPU_REPACK WHISPER_VERSION="1.9.6")
    target_compile_options(ears PRIVATE -O3 -march=armv8.2-a+dotprod+fp16 -w -ffunction-sections -fdata-sections)
    target_link_options(ears PRIVATE -Wl,--gc-sections)
    target_link_libraries(ears log dl)
endif()
