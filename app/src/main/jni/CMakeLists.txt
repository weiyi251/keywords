# SPDX-FileCopyrightText: 2015 - 2024 Rime community
#
# SPDX-License-Identifier: GPL-3.0-or-later

cmake_minimum_required(VERSION 3.18.0)

project(trime VERSION 3.0.0)

# Daily upgrades use the Android debug identity to preserve installations, not
# an unoptimized native decoder. Keep symbols for profiling, but match release
# execution and remove per-syllable DLOG work. Native debugger sessions can
# explicitly opt out; ordinary app/regression builds exercise the same engine.
option(HAOHAO_OPTIMIZE_DEBUG_NATIVE "Optimize the native engine in Debug builds" ON)
if(HAOHAO_OPTIMIZE_DEBUG_NATIVE)
  add_compile_options("$<$<CONFIG:Debug>:-O2>")
  add_compile_definitions("$<$<CONFIG:Debug>:NDEBUG>")
endif()

# for reproducible build
add_link_options("LINKER:--hash-style=both,--build-id=none")

set(CMAKE_MODULE_PATH "${CMAKE_CURRENT_SOURCE_DIR}/cmake" ${CMAKE_MODULE_PATH})

# general options
option(BUILD_SHARED_LIBS "" OFF)
option(BUILD_TESTING "" OFF)

# 2026-10-03：Rime.cmake 里的 TRIME_WITH_LUA 必须先于 Boost.cmake 求值，
# 否则 Boost.cmake 不知道该不该跳过 boost。默认 ON 与上游一致。
option(TRIME_WITH_LUA "Build librime-lua, which requires Boost" ON)

# option() 只创建 CMake 变量，不会成为 C++ 预定义宏。
# rime_jni.cc 用 #if TRIME_WITH_LUA 条件编译，必须显式导出 1/0，
# 否则 #if 会把未定义的标识符当成 0，与开关状态正好相反。
if(TRIME_WITH_LUA)
  add_compile_definitions(TRIME_WITH_LUA=1)
else()
  add_compile_definitions(TRIME_WITH_LUA=0)
endif()

include(Boost)

option(WITH_GFLAGS "Use gflags" OFF)
option(WITH_GTEST "Use googletest" OFF)
option(WITH_UNWIND "Enable libunwind support" OFF)
add_subdirectory(librime/deps/glog)
target_compile_options(
  glog_internal PRIVATE "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=.")

option(YAML_CPP_BUILD_TOOLS "" OFF)
option(YAML_CPP_BUILD_TESTS "" OFF)
option(YAML_CPP_INSTALL "" OFF)
add_subdirectory(librime/deps/yaml-cpp)

# enable compress for leveldb
option(SNAPPY_BUILD_TESTS "" OFF)
option(SNAPPY_BUILD_BENCHMARKS "" OFF)
option(SNAPPY_INSTALL "" OFF)
add_subdirectory(snappy)

set(HAVE_SNAPPY TRUE)
option(LEVELDB_BUILD_TESTS "" OFF)
option(LEVELDB_BUILD_BENCHMARKS "" OFF)
option(LEVELDB_INSTALL "" OFF)
add_subdirectory(librime/deps/leveldb)

add_subdirectory(librime/deps/marisa-trie)
target_compile_options(
  marisa PRIVATE "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=.")

set(LIBMARISA marisa)
option(USE_SYSTEM_MARISA "" ON)
add_subdirectory(OpenCC)
include(OpenccWorkarounds)

set(X11Keysym "${CMAKE_SOURCE_DIR}/librime/include")
include_directories("${X11Keysym}")

include(Rime)

# 手写识别（BSD-3），静态库被 zinnia_jni.cc 链进 rime_jni。
add_subdirectory(zinnia)

add_subdirectory(librime_jni)
