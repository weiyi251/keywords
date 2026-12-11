# SPDX-FileCopyrightText: 2015 - 2024 Rime community
#
# SPDX-License-Identifier: GPL-3.0-or-later

# if you want to add some new plugins, add them to librime_jni/rime_jni.cc too
#
# 2026-10-03：librime-lua 依赖 boost 1.89（解压后 5.8 万文件、567MB），
# 在 Windows 上仅 CMake configure 阶段就要 20 分钟以上，编译耗时以小时计。
# Lua 脚本插件对「打中文 + 看译词」这个使用场景没有价值，
# 因此加一个开关允许跳过 Lua 与 boost，只保留 octagram（八级）与 predict。
# 默认 ON 保持上游行为不变；本地构建可传 -DTRIME_WITH_LUA=OFF。
option(TRIME_WITH_LUA "Build librime-lua, which requires Boost" ON)

if(TRIME_WITH_LUA)
  set(RIME_PLUGINS librime-lua librime-octagram librime-predict)
else()
  # librime/plugins/CMakeLists.txt 用 file(GLOB "*") 扫目录决定编哪些插件，
  # 所以不能只在 RIME_PLUGINS 里去掉名字：残留的 librime-lua 目录仍会被扫到，
  # 而它需要 boost。必须让扫描看不到任何名字含 lua 的目录，直接删掉
  # （真正的源在 app/src/main/jni/librime-lua，不受影响）。
  file(REMOVE_RECURSE "${CMAKE_SOURCE_DIR}/librime/plugins/librime-lua")

  set(RIME_PLUGINS librime-octagram librime-predict)
endif()

# 挂载插件到 librime/plugins/
#
# 2026-10-03：不能用 `if(NOT EXISTS <dir>)` 判据。Windows 上创建符号链接
# 需要开发者模式或管理员权限，file(CREATE_LINK ... SYMBOLIC) 失败后会留下
# 一个**空目录**；下次构建 EXISTS 为真于是跳过复制，插件内容缺失，
# 报 "does not contain a CMakeLists.txt file"。
# 改为以 CMakeLists.txt 为判据，缺失就连空壳一起清掉再复制。
foreach(plugin ${RIME_PLUGINS})
  set(_plugin_target "${CMAKE_SOURCE_DIR}/librime/plugins/${plugin}")
  if(NOT EXISTS "${_plugin_target}/CMakeLists.txt")
    file(REMOVE_RECURSE "${_plugin_target}")
    file(COPY "${CMAKE_SOURCE_DIR}/${plugin}/"
         DESTINATION "${_plugin_target}")
  endif()
endforeach()

# librime-lua 的 thirdparty（lua 源码与依赖）
if(TRIME_WITH_LUA)
  set(_lua_thirdparty "${CMAKE_SOURCE_DIR}/librime/plugins/librime-lua/thirdparty")
  if(NOT EXISTS "${_lua_thirdparty}/lua5.4")
    file(REMOVE_RECURSE "${_lua_thirdparty}")
    file(COPY "${CMAKE_SOURCE_DIR}/librime-lua-deps/"
         DESTINATION "${_lua_thirdparty}")
  endif()
endif()

option(BUILD_TEST "" OFF)
option(BUILD_STATIC "" ON)
add_subdirectory(librime)
target_compile_options(
  rime-static PRIVATE "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=." "-Wno-error=deprecated-declarations")

if(TRIME_WITH_LUA)
  target_compile_options(
    rime-lua-objs PRIVATE "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=.")
endif()

target_compile_options(
  rime-octagram-objs PRIVATE "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=.")
