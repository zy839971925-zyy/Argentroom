cmake_minimum_required(VERSION 3.22)
project(ArgentroomJpegRawPairs LANGUAGES C CXX)
get_filename_component(REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../.." ABSOLUTE)
# The pinned, patched production LibRaw resolver and bundled JPEG codec.
# Research measurements are deliberately uninstrumented and single-threaded.
set(SFRAW_HOST_ENABLE_SANITIZERS OFF CACHE BOOL "" FORCE)
set(SFRAW_HOST_ENABLE_OPENMP OFF CACHE BOOL "" FORCE)
add_subdirectory("${REPO_ROOT}/lib/libraw/src/test/host" vendor)
add_executable(rawpair decode.cpp "${REPO_ROOT}/lib/libraw/src/main/cpp/raw_decoder.cpp")
target_compile_features(rawpair PRIVATE cxx_std_17)
target_include_directories(rawpair PRIVATE "${REPO_ROOT}/lib/libraw/src/main/cpp")
target_compile_definitions(rawpair PRIVATE USE_ZLIB=1 USE_JPEG=1)
target_compile_options(rawpair PRIVATE -fno-fast-math -ffp-contract=off)
target_link_libraries(rawpair PRIVATE sfraw_public_api_test_support)
