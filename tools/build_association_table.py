#!/usr/bin/env python3
"""Generate the static association table shipped in app assets.

Reference designs:
  - Qingjian keeps a static n-gram model and interpolates it with personal n-grams.
  - Rime's `librime-predict` ships a `predict.db` co-occurrence database and injects
    the predicted words into the candidate list (max_candidates defaults to 5).

This project already records personal pairs in association.db; this script supplies
the static half. Input files are already shipped with the app, so no new third-party
data source is introduced.

Output format consumed by AssociationDictionary.kt:

    <prefix>\t<successor>\t<frequency>[\tc]

The optional fourth column `c` marks a completion entry: clicking it replaces the
just-committed prefix (`git` -> `GitHub`) instead of appending. Hand-written
entries (symbols, Latin terms) live in app/dictionary/keywords/association-extra.tsv
and are merged on top of the generated table.
"""

from __future__ import annotations

from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SHARED = ROOT / "app" / "src" / "main" / "assets" / "shared"
ESSAY = SHARED / "essay.txt"
T2S_CHARS = SHARED / "opencc" / "TSCharacters.txt"
EXTRA = ROOT / "app" / "dictionary" / "keywords" / "association-extra.tsv"
OUTPUT = ROOT / "app" / "src" / "main" / "assets" / "keywords" / "association-zh.tsv"

# 2026-12-09: 2000 -> 200. 14,496 prefixes were not enough; users kept reporting
# "many words still have no suggestions". 200 keeps the asset near 2 MB while
# covering 48,756 prefixes (screened against the 374k-word essay list).
MIN_TWO_CHAR_PREFIX_FREQUENCY = 200
# 8 per prefix: "天气" ranks 8th under "天" (8751 vs 天赋 16414, 天下 14332...).
# With 6 it was silently cut, which is exactly the "明明很常用却联想不出来" complaint.
MAX_SUCCESSORS_PER_PREFIX = 8
MAX_SYMBOL_SUCCESSORS_PER_PREFIX = 8
MAX_SUCCESSOR_LENGTH = 4

# 2026-12-11: 实测二字前词的后继常被「的/是/在/就/也」这类单字虚词占满
# （「今天」前两名是「的/是」，「我们」里挤进「就/要/会/是」），追加后不成词，
# 真正像「下一个词」的候选反而被挤出前 8——用户反馈的「联想不准」。
# 只对**二字及以上**前词过滤；单字前词（天→气、你→们）的单字后继是必要的
# 词内补全，不能动。表在简化后生成，所以这里用简体。
FUNCTION_CHAR_SUCCESSORS = frozenset("的了着过地得是在也都就又还才而且但却吧啊呢吗嘛哦嗯呀呗和与及或被把给让于其之以从向对")


def load_traditional_to_simplified() -> dict[str, str]:
    mapping: dict[str, str] = {}
    for line in T2S_CHARS.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        columns = line.split("\t")
        if len(columns) != 2:
            continue
        candidates = columns[1].split()
        if candidates:
            mapping[columns[0]] = candidates[0]
    return mapping


def to_simplified(text: str, mapping: dict[str, str]) -> str:
    return "".join(mapping.get(char, char) for char in text)


def is_han(text: str) -> bool:
    return bool(text) and all("\u4e00" <= char <= "\u9fff" for char in text)


def load_word_frequencies(mapping: dict[str, str]) -> dict[str, int]:
    frequencies: dict[str, int] = {}
    for line in ESSAY.read_text(encoding="utf-8").splitlines():
        columns = line.split("\t")
        if len(columns) != 2:
            continue
        word = to_simplified(columns[0], mapping)
        try:
            frequency = int(columns[1])
        except ValueError:
            continue
        if frequency <= 0:
            continue
        frequencies[word] = frequencies.get(word, 0) + frequency
    return frequencies


def build_table(frequencies: dict[str, int]) -> dict[str, dict[str, int]]:
    common_two_char_prefixes = {
        word
        for word, frequency in frequencies.items()
        if len(word) == 2 and frequency >= MIN_TWO_CHAR_PREFIX_FREQUENCY
    }
    successors: dict[str, dict[str, int]] = defaultdict(lambda: defaultdict(int))
    for word, frequency in frequencies.items():
        for prefix_length in (1, 2):
            if len(word) <= prefix_length:
                continue
            prefix = word[:prefix_length]
            if prefix_length == 2 and prefix not in common_two_char_prefixes:
                continue
            successor = word[prefix_length:]
            if successor == prefix:
                continue
            if len(successor) > MAX_SUCCESSOR_LENGTH or not is_han(successor):
                continue
            successors[prefix][successor] += frequency
    return successors


def load_extra() -> list[tuple[str, str, int, bool]]:
    """Read the hand-maintained table; missing file simply means no extras."""
    if not EXTRA.is_file():
        return []
    entries: list[tuple[str, str, int, bool]] = []
    for line in EXTRA.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        columns = line.split("\t")
        if len(columns) < 2:
            continue
        prefix, successor = columns[0].strip(), columns[1].strip()
        if not prefix or not successor:
            continue
        # 权重列可省略；第三列写成 `c` 也识别为补全型（`git\tGitHub\tc`）。
        weight = 100000
        completion = False
        for cell in columns[2:]:
            cell = cell.strip()
            if cell == "c":
                completion = True
                continue
            try:
                weight = int(cell)
            except ValueError:
                pass
        entries.append((prefix, successor, weight, completion))
    return entries


def ordered_successors(prefix: str, items: dict[str, int]) -> list[tuple[str, int]]:
    """给一个前词排出最终写入的后继（已过滤、已截断）。渲染与计数共用同一口径。"""
    limit = MAX_SUCCESSORS_PER_PREFIX if is_han(prefix) else MAX_SYMBOL_SUCCESSORS_PER_PREFIX
    ranked = sorted(items.items(), key=lambda item: (-item[1], item[0]))
    if len(prefix) >= 2:
        ranked = [(s, f) for s, f in ranked if not (len(s) == 1 and s in FUNCTION_CHAR_SUCCESSORS)]
    return ranked[:limit]


def render_table(
    successors: dict[str, dict[str, int]],
    completions: dict[str, list[str]],
) -> str:
    lines = [
        "# Generated by tools/build_association_table.py; do not edit by hand.",
        "# Source: Rime essay.txt (LGPL-3.0) + app/dictionary/keywords/association-extra.tsv.",
        "# Format: <prefix>\\t<successor>\\t<frequency>[\\tc]",
    ]
    for prefix in sorted(successors):
        for successor, frequency in ordered_successors(prefix, successors[prefix]):
            lines.append(f"{prefix}\t{successor}\t{frequency}")
    for prefix in sorted(completions):
        for successor in completions[prefix]:
            lines.append(f"{prefix}\t{successor}\t0\tc")
    return "\n".join(lines) + "\n"


def main() -> None:
    mapping = load_traditional_to_simplified()
    frequencies = load_word_frequencies(mapping)
    successors = build_table(frequencies)

    completions: dict[str, list[str]] = defaultdict(list)
    for prefix, successor, weight, completion in load_extra():
        if completion:
            if successor not in completions[prefix]:
                completions[prefix].append(successor)
        else:
            successors[prefix][successor] += weight

    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_text(render_table(successors, completions), encoding="utf-8")

    pairs = sum(len(ordered_successors(prefix, items)) for prefix, items in successors.items())
    written_prefixes = sum(1 for prefix, items in successors.items() if ordered_successors(prefix, items))
    completion_pairs = sum(len(items) for items in completions.values())
    print(
        f"Wrote {OUTPUT.relative_to(ROOT)}: "
        f"{written_prefixes} append prefixes (of {len(successors)}), {pairs} append pairs, "
        f"{completion_pairs} completion entries"
    )


if __name__ == "__main__":
    main()
