cmake_minimum_required(VERSION 3.22.1)
project("tfs_speaker_calib_native")

add_library(deep_bass SHARED deep_bass.cpp)
target_link_libraries(deep_bass log)

add_library(measurement_io SHARED measurement_io.cpp)
target_link_libraries(measurement_io log aaudio)