cmake_minimum_required(VERSION 3.22.1)
project("deep_bass")
add_library(deep_bass SHARED deep_bass.cpp)
target_link_libraries(deep_bass log)