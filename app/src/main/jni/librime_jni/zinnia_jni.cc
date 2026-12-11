// SPDX-FileCopyrightText: 2026 KeyWords IME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

// 手写识别 JNI：模型 26MB 走 mmap，进程生命周期内常驻（与 Rime 会话同级）。
// classify 只从 Kotlin 侧单线程执行器进入，互斥锁仅覆盖 open 与 classify 的交错。

#include <jni.h>

#include <algorithm>
#include <memory>
#include <mutex>
#include <vector>

#include "jni-utils.h"
#include "zinnia.h"

namespace {

std::mutex g_mutex;
std::unique_ptr<zinnia::Recognizer> g_recognizer;

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_ime_keyboard_handwriting_ZinniaRecognizer_nativeOpenModel(
    JNIEnv *env, jclass clazz, jstring model_path) {
  std::lock_guard<std::mutex> lock(g_mutex);
  if (g_recognizer) return JNI_TRUE;
  auto recognizer = zinnia::Recognizer::create();
  if (!recognizer->open(CString(env, model_path))) {
    throwJavaException(env, recognizer->what());
    return JNI_FALSE;
  }
  g_recognizer.reset(recognizer);
  return JNI_TRUE;
}

// 单次分类：组一个 Character、classify 一次，把 top-N 的「字 + 分数」写回调用方
// 预分配的数组。多变体/多笔顺重排与按最高分合并的策略在 Kotlin 侧做，这层保持薄。
extern "C" JNIEXPORT jint JNICALL
Java_com_osfans_trime_ime_keyboard_handwriting_ZinniaRecognizer_nativeClassify(
    JNIEnv *env, jclass clazz, jint width, jint height, jintArray points,
    jintArray stroke_lengths, jint max_results, jobjectArray chars_out,
    jfloatArray scores_out) {
  g_mutex.lock();
  zinnia::Recognizer *recognizer = g_recognizer.get();
  g_mutex.unlock();
  if (recognizer == nullptr || max_results <= 0) return 0;
  const jsize point_count = env->GetArrayLength(points);
  const jsize stroke_count = env->GetArrayLength(stroke_lengths);
  if (point_count < 2 || stroke_count <= 0) return 0;

  std::vector<jint> point_data(static_cast<size_t>(point_count));
  env->GetIntArrayRegion(points, 0, point_count, point_data.data());
  std::vector<jint> length_data(static_cast<size_t>(stroke_count));
  env->GetIntArrayRegion(stroke_lengths, 0, stroke_count, length_data.data());

  std::unique_ptr<zinnia::Character> character(zinnia::Character::create());
  character->clear();
  character->set_width(static_cast<size_t>(width));
  character->set_height(static_cast<size_t>(height));
  jsize offset = 0;
  for (jsize stroke = 0; stroke < stroke_count; ++stroke) {
    const jsize count = length_data[stroke];
    for (jsize p = 0; p < count; ++p) {
      const jsize index = (offset + p) * 2;
      character->add(static_cast<size_t>(stroke), point_data[index],
                     point_data[index + 1]);
    }
    offset += count;
  }

  // Result 由 recognizer 内部持有并在下次 classify 时复用，
  // 这里在返回前就把字符串拷走，不把指针带出去。
  zinnia::Result *result =
      recognizer->classify(*character, static_cast<size_t>(max_results));
  if (result == nullptr) return 0;

  const size_t size = std::min(static_cast<size_t>(max_results), result->size());
  for (size_t i = 0; i < size; ++i) {
    env->SetObjectArrayElement(chars_out, static_cast<jsize>(i),
                               env->NewStringUTF(result->value(i)));
    const float score = result->score(i);
    env->SetFloatArrayRegion(scores_out, static_cast<jsize>(i), 1, &score);
  }
  return static_cast<jint>(size);
}
