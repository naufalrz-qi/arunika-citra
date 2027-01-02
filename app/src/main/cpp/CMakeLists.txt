cmake_minimum_required(VERSION 3.22.1)
project(lyrics C CXX)
set(CMAKE_CXX_STANDARD 17)

# Setiap jenis prosesor HP punya library-nya sendiri, dan yang paling cepat dipilih saat aplikasi berjalan.
set(BUILD_SHARED_LIBS ON CACHE BOOL "")
set(GGML_BACKEND_DL ON CACHE BOOL "")
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "")
set(GGML_NATIVE OFF CACHE BOOL "")
set(GGML_OPENMP OFF CACHE BOOL "")
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "")
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "")
add_subdirectory(${CMAKE_SOURCE_DIR}/../../../../whisper whisper)

add_library(lyrics SHARED lyrics.cpp)
target_link_libraries(lyrics whisper ggml android)
