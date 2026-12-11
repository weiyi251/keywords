# SPDX-FileCopyrightText: 2026 KeyWords IME contributors
# SPDX-License-Identifier: GPL-3.0-or-later

"""生成手写候选拼音注释用的 汉字→拼音 表。

数据源：app/src/main/assets/shared/luna_pinyin.dict.yaml（朙月拼音单字表，
上游 Rime 数据 submodule）。抽取所有单字条目，多音字取权重（百分比）最高
的一条，去掉调号数字，按 Unicode 码点排序输出：

    字<TAB>拼音

输出：app/src/main/assets/keywords/hanzi_pinyin.txt（UTF-8，无 BOM，LF）。

读端：HanziPinyin.kt（二分查找，要求按键点排序——改输出格式必须同步改读端）。
用法：python tools/gen_hanzi_pinyin.py
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
SOURCE = REPO / "app/src/main/assets/shared/luna_pinyin.dict.yaml"
TARGET = REPO / "app/src/main/assets/keywords/hanzi_pinyin.txt"

# luna_pinyin 的权重列形如 "99.98%" 或缺失。
WEIGHT = re.compile(r"^([\d.]+)%$")


def main() -> int:
    best: dict[str, tuple[str, float]] = {}
    in_records = False
    for raw in SOURCE.read_text(encoding="utf-8").splitlines():
        if raw.strip() == "...":
            in_records = True
            continue
        if not in_records or "\t" not in raw:
            continue
        parts = raw.split("\t")
        if len(parts) < 2:
            continue
        char, pinyin = parts[0], parts[1]
        if len(char) != 1:
            continue
        code = ord(char)
        # 只要 CJK 统一表意文字区（含扩展 A）；部首符号/注音符号不要。
        if code < 0x3400 or code > 0x9FFF:
            continue
        pinyin = re.sub(r"[1-5]$", "", pinyin.strip())
        weight = 1.0
        if len(parts) >= 3:
            m = WEIGHT.match(parts[2].strip())
            if m:
                weight = float(m.group(1))
        if char not in best or weight > best[char][1]:
            best[char] = (pinyin, weight)

    if not best:
        print("no entries extracted", file=sys.stderr)
        return 1

    lines = [f"{char}\t{best[char][0]}" for char in sorted(best, key=ord)]
    TARGET.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    print(f"written {len(lines)} entries -> {TARGET}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
