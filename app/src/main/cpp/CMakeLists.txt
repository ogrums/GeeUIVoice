# JNI bridge to the Rockchip NPU runtime (rknpu2 1.4.0, BSD-3, see LICENSE-rknpu2.txt).
# librknnrt.so is not linked: it is dlopen()ed by full path from the APK's own lib folder,
# so the system /vendor/lib64/librknnrt.so (1.3.0, crashes on our models) is never used.
cmake_minimum_required(VERSION 3.22.1)
project(ruxrknn C)

add_library(ruxrknn SHARED rux_rknn.c)
target_include_directories(ruxrknn PRIVATE include)
target_compile_options(ruxrknn PRIVATE -Wall -Wextra -O2)
target_link_libraries(ruxrknn dl log)
