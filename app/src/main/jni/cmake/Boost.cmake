# SPDX-FileCopyrightText: 2015 - 2024 Rime community
#
# SPDX-License-Identifier: GPL-3.0-or-later

set(BOOST_VERSION 1.89.0)

# 2026-10-03：只有 librime-lua 需要 boost。TRIME_WITH_LUA=OFF 时整段跳过，
# 省掉 98MB 下载、567MB 解压、5.8 万文件的configure 遍历与后续编译。
# Boost 1.89 的 include/boost 里有大量 .ipp 模板，单独编译耗时以小时计。
if(NOT TRIME_WITH_LUA)
  # 2026-10-03：即使不编 librime-lua，librime 自己的 rime/common.h 也 include 了
  # boost/signals2/connection.hpp，所以 boost 头文件仍然必需。
  #
  # 但不需要 add_subdirectory(boost)：那一步会做 bcp 头文件展平
  # （把 libs/*/include/boost/* 汇成顶层 boost/ 目录），5.8 万文件在 Windows 上
  # configure 要 20 分钟以上、编译以小时计。
  # boost 1.89 是「每个库一个 include 目录」的新布局，直接把 libs/*/include
  # 全部加进 include 路径即可，编译结果完全一致。
  # boost 解压在${CMAKE_SOURCE_DIR}/boost（= app/src/main/jni/boost）。
  # 手动预解压时若放在别处，这里也一并接受。
  set(BOOST_ROOT "${CMAKE_SOURCE_DIR}/boost")
  if(NOT EXISTS "${BOOST_ROOT}/libs")
    # app/src/main/jni → app/boost 是三层上溯
    if(EXISTS "${CMAKE_SOURCE_DIR}/../../../boost/libs")
      set(BOOST_ROOT "${CMAKE_SOURCE_DIR}/../../../boost")
    endif()
  endif()
  file(GLOB _boost_lib_includes "${BOOST_ROOT}/libs/*/include")
  if(NOT _boost_lib_includes)
    message(FATAL_ERROR
      "TRIME_WITH_LUA=OFF 仍需要 boost 头文件（librime/src/rime/common.h 依赖 "
      "boost/signals2），但 ${BOOST_ROOT}/libs/*/include 下什么都没找到。"
      "请先完整构建一次（不带 -Ptrime.withLua=false）以下载并解压 boost。")
  endif()
  list(APPEND BOOST_INCLUDE_LIBRARIES "")
  foreach(dir ${_boost_lib_includes})
    include_directories(SYSTEM "${dir}")
  endforeach()
  list(LENGTH _boost_lib_includes _boost_include_count)
  message(STATUS
    "TRIME_WITH_LUA=OFF: using ${_boost_include_count} Boost header dirs directly, "
    "skipping add_subdirectory(bcp)")
  set(BOOST_LIBRARIES "")
  return()
endif()

if(NOT EXISTS "boost-${BOOST_VERSION}.tar.xz")
  message(STATUS "Downloading Boost ${BOOST_VERSION} ......")
  file(
    DOWNLOAD
    "https://github.com/boostorg/boost/releases/download/boost-${BOOST_VERSION}/boost-${BOOST_VERSION}-cmake.tar.xz"
    boost-${BOOST_VERSION}.tar.xz
    EXPECTED_HASH
      SHA256=67acec02d0d118b5de9eb441f5fb707b3a1cdd884be00ca24b9a73c995511f74
    SHOW_PROGRESS)

  message(STATUS "Remove older version Boost")
  file(REMOVE_RECURSE "${CMAKE_SOURCE_DIR}/boost")
endif()

if(NOT EXISTS "${CMAKE_SOURCE_DIR}/boost")
  message(STATUS "Extracting Boost ${BOOST_VERSION} ......")
  file(ARCHIVE_EXTRACT INPUT boost-${BOOST_VERSION}.tar.xz DESTINATION
       ${CMAKE_SOURCE_DIR})
  file(RENAME "boost-${BOOST_VERSION}" boost)
endif()

set(BOOST_INCLUDE_LIBRARIES
    algorithm
    crc
    dll
    interprocess
    range
    regex
    scope_exit
    signals2
    utility
    uuid)

add_subdirectory(boost EXCLUDE_FROM_ALL)
