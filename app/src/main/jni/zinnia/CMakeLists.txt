# SPDX-FileCopyrightText: 2026 KeyWords IME contributors
#
# SPDX-License-Identifier: GPL-3.0-or-later

# zinnia 0.07-dev (https://github.com/taku910/zinnia, BSD-3-Clause)，
# 2026-10-25 为手写键盘 vendor 进来；只保留识别引擎核心，
# trainer.cpp / zinnia_convert.cpp / zinnia_learn.cpp / libzinnia.cpp（C API + 训练 + CLI）未引入。
# config.h 是上游 configure 生成后提交在仓库里的版本，Android 全部满足
# （HAVE_MMAP、HAVE_SYS_MMAN_H 等），经 HAVE_CONFIG_H 生效。
add_library(
  zinnia STATIC
  character.cpp
  feature.cpp
  param.cpp
  recognizer.cpp
  sexp.cpp
  svm.cpp
)
target_compile_definitions(zinnia PRIVATE HAVE_CONFIG_H)
target_compile_options(
  zinnia PRIVATE "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=."
)
target_include_directories(zinnia PUBLIC ${CMAKE_CURRENT_SOURCE_DIR})
