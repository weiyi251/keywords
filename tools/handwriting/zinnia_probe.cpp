// 离线调参探针：读模型 + stdin 坐标，输出 classify top-N。
// 用法：zinnia_probe <model> <nbest> < width_height 与 "sid x y" 行
// 用 NDK clang 编译成 x86_64 可执行文件在模拟器 /data/local/tmp 运行（本机无桌面编译器）。

#include <cstdio>
#include <iostream>
#include <string>
#include <vector>

#include "zinnia.h"

int main(int argc, char **argv) {
  if (argc < 3) {
    std::fprintf(stderr, "usage: %s <model> <nbest>\n", argv[0]);
    return 1;
  }
  zinnia::Recognizer *recognizer = zinnia::Recognizer::create();
  if (!recognizer->open(argv[1])) {
    std::fprintf(stderr, "open failed: %s\n", recognizer->what());
    return 1;
  }
  const int nbest = std::atoi(argv[2]);

  int width = 256, height = 256;
  std::cin >> width >> height;
  std::vector<std::vector<std::pair<int, int>>> strokes;
  std::string sid;
  int x, y;
  while (std::cin >> sid >> x >> y) {
    const int id = std::atoi(sid.c_str());
    if (static_cast<int>(strokes.size()) <= id) strokes.resize(id + 1);
    strokes[id].emplace_back(x, y);
  }

  zinnia::Character *character = zinnia::Character::create();
  character->clear();
  character->set_width(width);
  character->set_height(height);
  for (size_t s = 0; s < strokes.size(); ++s) {
    for (const auto &p : strokes[s]) {
      character->add(s, p.first, p.second);
    }
  }
  zinnia::Result *result = recognizer->classify(*character, nbest);
  if (result == 0) {
    std::fprintf(stderr, "classify failed: %s\n", recognizer->what());
    return 2;
  }
  for (size_t i = 0; i < result->size(); ++i) {
    std::printf("%zu %s %.6f\n", i, result->value(i), result->score(i));
  }
  return 0;
}
