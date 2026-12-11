#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 KeyWords IME contributors
#
# SPDX-License-Identifier: GPL-3.0-or-later

"""从青简 Qingjian 的释义表生成键词使用的 .hhdict 二进制词典。

.hhdict 是键词 `CandidateTranslationRepository` 读取的私有容器，
格式与 `CedictDictionaryGenerator.writeDictionary` 完全一致：

    magic       8 字节  "HHDICT2\\0"
    formatVersion    int32  = 2
    releaseLength    int32
    entryCount       int32
    indexOffset      int32
    dataOffset       int32
    release          UTF-8
    index            entryCount * 24 字节，每条 (key,translation,phonetic) 各 (offset:int32,len:int32)
    data             三段按记录顺序拼接的 UTF-8 字节

所有整数小端。索引按键的 UTF-8 字节序升序，读端用二分查找。

输入是青简的 `assets/glossary/glossary-<lang>.tsv`，格式 `词\\t[词性. ]译词[|读音]`。
输出按语言分文件，release 段写清来源与词性策略，方便日后排查。
"""

from __future__ import annotations

import argparse
import re
import struct
import sys
from dataclasses import dataclass
from pathlib import Path

FORMAT_VERSION = 2
INDEX_RECORD_SIZE = 24
MAGIC = b"HHDICT2\x00"

# 一个中文词在青简表里可以有第二个英文说法，而容器一个 key 只能存一条 value，
# 于是用 ASCII 单元分隔符把它们并到同一个 value 里。这个字符不可能通过
# normalize_translation 的字符集白名单，所以只可能由这里写进去。
SENSE_SEPARATOR = "\x1f"

# 与 TranslationQuality.CedictDictionaryGenerator 保持一致的词性写法
PART_OF_SPEECH = re.compile(r"^([a-z]{1,6}\.)\s+(.+)$")
# 括号内补充读音，如 `开发|kaifa`
READING_SUFFIX = re.compile(r"\s*\|[^|]*$")

LATIN_LETTER = re.compile(r"[A-Za-z]")
REPEATED_WHITESPACE = re.compile(r"\s{2,}")
ABNORMAL_PUNCTUATION = re.compile(r"[!?.,]{2,}")
# 拉丁语系（英/西）的允许字符集。
# 必须覆盖西语重音字母：-metalica 写作 metálica，pájaro 带á，
# 早期版本漏了这些字符导致 4.4 万条西语被误杀。
# 也放行撇号（l'homme）与连字符（grand-père）。
LATIN_TRANSLATION = (
    "A-Za-z"
    "À-ÖØ-öø-ÿ"  # 西/北欧/德/法：À-Ö Ø-ö ø-ÿ
    "Ā-ſ"  # 拉丁扩展 A（ā ē ī ō ū 与 æ œ 等）
    "0-9"
    # 连字符与撇号必须前置：放在末尾会和 ? 组成 "? - ’" 这样的意外范围，
    # 把single-minded、one-size-fits-all 这类词整批误杀。
    "-’/'&+,.!? "  # 词内撇号与连字符是西语/法语正字法的一部分
)
ALLOWED_TRANSLATION = re.compile(f"[{LATIN_TRANSLATION}]+")
# 日语：汉字、平假名、片假名、中点与长音
ALLOWED_TRANSLATION_JA = re.compile(r"[぀-ヿ一-鿿々〆ー・][぀-ヿ一-鿿々〆ー・ a-zA-Z0-9、。？！]*")
# 结构性元数据：这类译词是词典的交叉引用，不是词义。
#
# 只保留 CC-CEDICT 那种「整条就是一个引用」的写法。
# 原来还包含 "see " / "surname " 这类前缀，但青简数据里
# "see you next time"、"surname 王" 是正常短语，会被整批误杀。
STRUCTURAL_PREFIXES = (
    "CL:",
    "abbr. for",
    "classifier for",
    "old variant of",
    "variant of",
)
# 生僻/古旧标记，对学习无用。
# 注意 "literary" 会误伤 "literary particles"（之乎者也）这类正常短语，
# 但这类词本身确实是文言词，丢掉可接受。
REJECTED_MARKERS = ("dialect", "archaic", "obsolete")

# 好好输入法原版上限是 18 码点（只容一个英文单词）。
# 青简数据 69% 是有用的动词短语，这里放宽到 42，足够放下 "over ten thousand"。
MAX_TRANSLATION_CODE_POINTS = 42

# 每种语言的字符集策略。
#
# 拉丁语系沿用原版的「单一拉丁词」假设；日语必须放行假名，
# 否则 99% 的条目会被 ALLOWED_TRANSLATION 拒掉（实测 24.8 万词只剩 78 条）。
LATIN = "latin"
CJK = "cjk"
LANGUAGE_SCRIPTS = {"en": LATIN, "es": LATIN, "ja": CJK}

# CJK 译词至少要有一个假名或汉字
KANA_OR_KANJI = re.compile(r"[぀-ヿ一-鿿]")

# CJK 语言里「至少要有两个字母」这条检查没有意义：
# 汉语的「是」「好」都是合法且高价值的译词。
# 实际阈值直接写在 normalize_translation 里按分支判定。


@dataclass(frozen=True)
class Entry:
    key: str
    translation: str
    phonetic: str | None


def normalize_translation(raw: str, script: str = LATIN) -> str | None:
    """把青简的一行译词清洗成可上屏的字符串。返回 None 表示丢弃。

    script 决定字符集策略：拉丁语系要求至少两个字母，日语放行假名与汉字。
    """
    text = raw.strip()
    if not text:
        return None

    # 去掉 `开发|kaifa` 里的读音段：候选栏空间紧，读音另走音标字典
    text = READING_SUFFIX.sub("", text).strip()

    # 词性前缀（如 "v. chew"）按原文保留在译词里，展示层用
    # TranslationParts.splitTranslationPos 拆分后渲染在译词左侧。
    # 字符集与内容校验只针对剥掉前缀的正文——日语等字符集要求
    # 首字符是假名/汉字，ASCII 词性前缀会把它整体误杀。
    pos_match = PART_OF_SPEECH.match(text)
    pos_prefix = pos_match.group(1) + " " if pos_match else ""
    body = pos_match.group(2).strip() if pos_match else text
    if not body:
        return None

    if script == CJK:
        # 结构性前缀与古旧标记是英文词典的说法，对CJK 译词不适用
        if not KANA_OR_KANJI.search(body):
            return None
    else:
        if not LATIN_LETTER.search(body):
            return None
        if any(body.lower().startswith(p) for p in STRUCTURAL_PREFIXES):
            return None
        if any(m in body.lower() for m in REJECTED_MARKERS):
            return None

    body = REPEATED_WHITESPACE.sub(" ", body).strip(" ,;:")
    if not body:
        return None

    allowed = ALLOWED_TRANSLATION_JA if script == CJK else ALLOWED_TRANSLATION
    if not allowed.fullmatch(body):
        return None
    # 允许 "Co., Ltd" 这类公司后缀里的 ".," ，只拦真正的异常标点
    # （连续三个以上、或句中反复出现的感叹问号）。
    collapsed = ABNORMAL_PUNCTUATION.sub("", body)
    if ABNORMAL_PUNCTUATION.search(collapsed):
        return None
    if any(ch in body for ch in "()[]"):
        return None
    # 长度按上屏全文（含词性前缀）计算，候选栏宽度是硬约束
    if len(pos_prefix) + len(body) > MAX_TRANSLATION_CODE_POINTS:
        return None
    # 禁掉纯数字与单个字母（"a"、"D.C" 之类），它们作为译词没有信息量。
    # CJK 不适用：汉语的「是」「好」都是合法且高价值的译词。
    if script == CJK:
        if not re.search(r"[぀-ヿ一-鿿]", body):
            return None
    elif not re.search(r"[A-Za-zÀ-ÿĀ-ſ]{2,}", body):
        return None
    return pos_prefix + body


def read_glossary(path: Path, script: str = LATIN) -> tuple[list[Entry], dict[str, int]]:
    entries: list[Entry] = []
    stats = {"lines": 0, "no_translation": 0, "rejected": 0, "no_reading": 0, "with_reading": 0, "with_senses": 0}

    with path.open(encoding="utf-8") as handle:
        for line in handle:
            line = line.rstrip("\n")
            if not line.strip() or line.startswith("#"):
                continue
            stats["lines"] += 1
            columns = line.split("\t")
            key = columns[0].strip()
            if not key or len(columns) < 2 or not columns[1].strip():
                stats["no_translation"] += 1
                continue
            if "|" in columns[1]:
                stats["with_reading"] += 1
            else:
                stats["no_reading"] += 1

            translation = normalize_translation(columns[1], script)
            if translation is None:
                stats["rejected"] += 1
                continue
            # 青简的读音是该语言的音读（假名/拼音），与英文 IPA 不同源；
            # 拉丁语系统一走 ipa-dict 二次补全，CJK 直接留空。
            senses = [translation]
            if len(columns) > 2:
                # 第三列是同一个中文词的另一个英文说法。第二义项单独过一遍
                # 同样的质量过滤，不合格就只丢这一义项，不影响主译词。
                alternative = normalize_translation(columns[2], script)
                if alternative is not None and alternative not in senses:
                    senses.append(alternative)
                    stats["with_senses"] += 1
            entries.append(Entry(key=key, translation=SENSE_SEPARATOR.join(senses), phonetic=None))

    return entries, stats


def write_dictionary(entries: list[Entry], release: str, output: Path) -> int:
    """写出 .hhdict。索引必须按键的 UTF-8 字节序**严格递增**，否则读端整本拒绝。

    读端 compareKey 是 `and 0xff` 的无符号字节比较，与 Python 的 bytes 比较同序。
    重复 key 在这里直接抛，不留到运行时被 load() 吞成空词典
    （那表现为「装得上、译词全没了、日志干净」）。
    """
    ordered = sorted(entries, key=lambda item: item.key.encode("utf-8"))
    for left, right in zip(ordered, ordered[1:]):
        if left.key == right.key:
            raise ValueError(f"词典里有重复 key：{left.key!r}")

    release_bytes = release.encode("utf-8")
    index_offset = len(MAGIC) + 4 * 5 + len(release_bytes)
    data_offset = index_offset + len(ordered) * INDEX_RECORD_SIZE

    payloads: list[tuple[bytes, bytes, bytes]] = []
    running = 0
    for entry in ordered:
        key = entry.key.encode("utf-8")
        translation = entry.translation.encode("utf-8")
        phonetic = b""
        payloads.append((key, translation, phonetic))
        running += len(key) + len(translation)

    with output.open("wb") as handle:
        handle.write(MAGIC)
        handle.write(struct.pack("<5i", FORMAT_VERSION, len(release_bytes), len(ordered), index_offset, data_offset))
        handle.write(release_bytes)
        offset = 0
        for key, translation, phonetic in payloads:
            handle.write(struct.pack("<6i", offset, len(key), offset + len(key), len(translation), offset + len(key) + len(translation), len(phonetic)))
            offset += len(key) + len(translation) + len(phonetic)
        for key, translation, phonetic in payloads:
            handle.write(key)
            handle.write(translation)
            handle.write(phonetic)

    return len(ordered)


def main() -> int:
    parser = argparse.ArgumentParser(description="从青简释义表生成 .hhdict")
    parser.add_argument("--source", required=True, type=Path, help="glossary-<lang>.tsv")
    parser.add_argument("--output", required=True, type=Path, help="输出的 .hhdict 路径")
    parser.add_argument("--release", required=True, help="写入头部 release 段，如 qingjian-2026-09-05-en")
    parser.add_argument(
        "--language",
        default="en",
        choices=sorted(LANGUAGE_SCRIPTS),
        help="学习语言，决定字符集策略（拉丁语系或 CJK）",
    )
    args = parser.parse_args()

    if not args.source.is_file():
        print(f"找不到输入文件：{args.source}", file=sys.stderr)
        return 1

    script = LANGUAGE_SCRIPTS[args.language]
    entries, stats = read_glossary(args.source, script)
    if not entries:
        print("没有生成任何条目，源文件格式可能不对", file=sys.stderr)
        return 1

    args.output.parent.mkdir(parents=True, exist_ok=True)
    count = write_dictionary(entries, args.release, args.output)

    dropped_pct = stats["rejected"] * 100 // max(stats["lines"], 1)
    print(f"{args.source.name} [{script}]: 读入 {stats['lines']} 条，写入 {count} 条，丢弃 {stats['rejected']} 条（{dropped_pct}%）")
    if stats["with_reading"]:
        print(f"  含青简读音段 {stats['with_reading']} 条，已剥离（音标另走 ipa-dict）")
    print(f"  并入第二英文义项 {stats['with_senses']} 条（{stats['with_senses'] * 100 // max(stats['lines'], 1)}%），展示端按高亮词书择一")
    print(f"  输出 {args.output} （{args.output.stat().st_size} 字节）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
