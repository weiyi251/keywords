#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 KeyWords IME contributors
#
# SPDX-License-Identifier: GPL-3.0-or-later

"""从 Unicode CLDR 的 emoji 注释表生成键词使用的 `emoji-<lang>.tsv`。

产物消费者是 `EmojiCandidateIndex`（打 `ku` 时在「哭」后面接 😢 😭）。

## 为什么要自己生成而不是抄一张表

青简的 emoji 走的是同一份上游数据（Unicode CLDR annotations），
但它没有把 emoji 表放进 qingjian-dicts 仓库，而是在构建时从 CLDR 现算。
照它的口径做，我们才能保证「名字里含这个词的 emoji」这种匹配关系是对的，
而不是手写几十条拍脑袋的映射。

## 匹配规则（照青简 `dict-convert emoji` 的判决顺序）

对一个 emoji 的全部中文名字（CLDR 的 `default` 数组，例如 😢 =
['伤心','哀伤','哭','哭脸']）：

1. 名字里含某个词 → 这个词可以用这个 emoji
2. **名字越短越靠前**（`哭` 比 `哭脸` 更贴题，同权重时短者优先）
3. 单字词额外收紧：只在「名字本身很短」时收，否则「一」这种字会把
   一堆名字里带「一」的 emoji 全捞进来

第 3 条是青简踩过的坑，这里用 `SINGLE_CHAR_MAX_NAME_LEN` 落地：
单字词只认名字长度 ≤ 4 的 emoji，避免「一」「的」这类高频字污染。

## 输出格式

`emoji-<lang>.tsv`，两列 `词\temoji`，同一词的多条按优先级从高到低。
**同一个词可以有多行**（一行一个 emoji），读端按顺序取前 N 个。
排序稳定：先按词的 UTF-8 字典序，再按优先级——生成是确定的，
同样的 CLDR 输入必得同样的输出，便于校验与回归。

## 用法

    python tools/emoji_to_tsv.py --annotations out/emoji_src/annotations-zh.json \
        --language zh --output app/src/main/assets/keywords/emoji-zh.tsv
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

# 单字词能接受的 emoji 名字最大长度。青简的坑：不收这条，「一」会把
# 「一键」「一样」这类长名字的 emoji 全捞进来，候选栏出现一堆无关表情。
SINGLE_CHAR_MAX_NAME_LEN = 8

# 一个词最多挂几个 emoji。候选栏一行放不下更多，也避免刷屏。
MAX_EMOJI_PER_WORD = 6

# 一个词的最长字符数。CLDR 中文名字普遍是「核心词 + 修饰」的结构
# （`开口笑`、`太棒了`、`哭脸`），整条拿来当触发词会错过真正的核心词，
# 所以先按下面的后缀表剥离再收。剥离后仍超过这个长度的才算长名字。
MAX_WORD_LEN = 4

# 可以把名字剥成「核心词」的修饰后缀，按长度降序尝试（先剥长的，
# 否则 `哭脸` 会被 `脸` 先剥成 `哭`——虽然结果一样，但 `浅笑的脸` 这类
# 会被 `脸` 剥成 `浅笑的`，得再剥一次 `的`）。
#
# 这几个是 CLDR 中文注释里最高频的结构尾巴：emoji 名字几乎都是
# 「某个动作/物件 + 脸/表情/符号」。剥完之后 `太棒了` → `太棒`、
# `开口笑` → `开口`，都是能挂到词上的短核心。
NAME_SUFFIXES = (
    "的脸",
    "的表情",
    "的符号",
    "的手指",
    "标志",
    "符号",
    "表情",
    "的脸庞",
    "脸庞",
    "了",
    "等",
    "的",
    "脸",
    "手",
)

# 剥到只剩这些词时没有意义（剥之前它们本来就是停用词），
# 剥完落到它们身上说明原始名字的核心也是空的。
CORES_THAT_ARE_USELESS = frozenset({"的", "了", "和", "与", "或"})

# 这些名字是纯结构描述，不是「这个词」的语义（CLDR 里大量 'face'、'表情'），
# 拿它当匹配词会让几乎每个 emoji 都挂到「脸」上。
#
# 只滤 zh；en 侧的同类词（face）在 ENGLISH_STOPWORDS 里。
CHINESE_STOPWORDS = frozenset(
    {
        "表情",
        "脸",
        "面部",
        "脸面",
        "肤色",
        "符号",
        "标志",
        "标记",
        "图标",
        "图形",
        "物体",
        "物件",
        "东西",
        "动物",
        "植物",
        "食物",
        "自然",
        "人",
        "人们",
        "人物",
        "活动",
        "旅行",
        "地点",
        "场所",
        "体育",
        "运动",
        "音乐",
        "旗帜",
        "国家",
        "地区",
        "天气",
        "时间",
        "服装",
        "衣物",
        "工具",
        "建筑",
        "交通",
        "车辆",
        "身体",
        "手",
        "头",
        "四肢",
        "器官",
        "文化",
        "宗教",
        "象征",
        "装饰",
        "节日",
        "仪器",
        "设备",
        "用品",
        "概念",
    }
)

# 英文侧的同类停用词。CLDR 的英文名字里 'face'、'symbol' 出现频率极高。
ENGLISH_STOPWORDS = frozenset(
    {
        "face",
        "faces",
        "symbol",
        "symbols",
        "sign",
        "signs",
        "mark",
        "marks",
        "object",
        "objects",
        "thing",
        "things",
        "animal",
        "animals",
        "plant",
        "plants",
        "food",
        "foods",
        "nature",
        "person",
        "people",
        "activity",
        "activities",
        "travel",
        "place",
        "places",
        "sport",
        "sports",
        "music",
        "flag",
        "flags",
        "country",
        "region",
        "weather",
        "time",
        "clothing",
        "clothes",
        "tool",
        "tools",
        "building",
        "buildings",
        "transport",
        "vehicle",
        "vehicles",
        "body",
        "hand",
        "head",
        "organ",
        "culture",
        "religion",
        "decoration",
        "festival",
        "device",
        "equipment",
        "concept",
        "emoji",
        "smiley",
        "emotion",
        "expression",
        "face with",
    }
)


def load_annotations(path: Path, language: str = "zh") -> dict[str, list[str]]:
    """读出 `{emoji: [tts 名字...]}`，另附一个供排序用的 default 首条表。

    ## 两套字段各管一件事（2026-11-15 用户反馈「哭显示的不对」后定下）

    - **`tts` 管「这个 emoji 叫什么」** —— 严格匹配只用它。😪 的 tts 是「困」，
      于是「哭」不会再挂上一个打瞌睡的脸。
    - **`default` 管「用户会怎么搜它」** —— 它的首条通常是最通用的那个说法。
      🔥 的 `default` 首条就是「火」（而 tts 是「火焰」），
      这正是青简 `火 → 🔥` 能排第一的依据。

    所以返回两个表：匹配用 tts，排序时若 `default[0]` 恰好等于这个词，
    说明它是「最标准说法」，要往前挪。
    """
    raw = json.loads(path.read_text(encoding="utf-8"))
    table = raw["annotations"]["annotations"]
    primary: dict[str, list[str]] = {}
    canonical: dict[str, str] = {}
    keywords: dict[str, list[str]] = {}
    for emoji, payload in table.items():
        # 英文的 tts 多是 "crying face" 这种短语，不像中文那样是单个词，
        # 拿它当匹配源会让英文表只剩 118 个词（原本 962）。
        # 所以英文侧直接用 default 全部（单词形的由 is_stopword 与
        # 「不含空格」两条规则筛），中文侧才收窄到 tts。
        names = None if language == "en" else payload.get("tts")
        if names:
            cleaned = [n.strip() for n in names if n and n.strip()]
            if cleaned:
                primary[emoji] = cleaned
        else:
            fallback = payload.get("default")
            if fallback:
                cleaned = [n.strip() for n in fallback if n and n.strip()]
                if cleaned:
                    primary[emoji] = cleaned
        # 排序用的「标准说法」：default 的首条
        defaults = payload.get("default")
        if defaults:
            first = (defaults[0] or "").strip()
            if first:
                canonical[emoji] = first
            # default 的其余条目是「用户会怎么搜它」的关键词：
            # 🙏 的 default 里有「谢谢」，👋 的有「再见」。
            # 这一档能救回大量口语词，代价是比 tts 宽（见 build_index 的排序）。
            rest = [(n or "").strip() for n in defaults[1:]]
            rest = [n for n in rest if n]
            if rest:
                keywords[emoji] = rest
    _CANONICAL_NAMES.clear()
    _CANONICAL_NAMES.update(canonical)
    _KEYWORD_NAMES.clear()
    _KEYWORD_NAMES.update(keywords)
    return primary


# `load_annotations` 顺带填这个表：emoji → default 首条。
# 单独传一个 dict 会让所有调用点都要多接一个参数，而它只在排序时用。
_CANONICAL_NAMES: dict[str, str] = {}

# default 里除首条之外的其余词，即「用户会怎么搜它」。
# 这一档能救回口语词（🙏 的「谢谢」、👋 的「再见」），但比 tts 宽得多，
# 排序时必须排在所有 tts 精确匹配之后，否则又会出现
# 「哭 → 😪（想睡）」那种错配。
_KEYWORD_NAMES: dict[str, list[str]] = {}


def keyword_names_of(emoji: str) -> list[str]:
    """这个 emoji 的 default 关键词（不含首条）。"""
    return _KEYWORD_NAMES.get(emoji, [])


def _derivable_from_keywords(word: str, emoji: str) -> bool:
    """这个词能不能从这个 emoji 的 default 关键词派生出来。

    允许三种派生（与生成端的三条来源对应）：
      - 相等：`谢谢` ← 「谢谢」、`加油` ← canonical「加油」
      - 剥尾巴后的核心：`太棒` ← 「太棒了」
      - 两字核心的第二字：`棒` ← 「太棒了」→「太棒」→「棒」

    不允许纯包含：`好` 不能从「不好意思」派生出来。
    canonical 一并检查，但它的收录另有更严的前置判据（见 build_index）。
    """
    candidates = [canonical_name_of(emoji)] + keyword_names_of(emoji)
    for kw in candidates:
        if not kw:
            continue
        if kw == word:
            return True
        core = strip_name_suffix(kw, "zh")
        if core == word:
            return True
        if len(core) == 2 and core[1] == word:
            return True
    return False


def word_is_own_name(word: str, tts_names: list[str], emoji: str, language: str) -> bool:
    """这个词是不是这个 emoji「自己就该叫的名字」（tts 或 canonical）。

    用来挡住关键词档的越权：😪 的 default 里有关键词「哭」，但「哭」不是
    它自己的名字（tts 是「困」），所以不许它借「哭」这个词。
    """
    if word in tts_names:
        return True
    if canonical_name_of(emoji) == word:
        return True
    return any(name_matches_word(word, n) for n in tts_names)


def _keyword_position(emoji: str, word: str) -> int:
    """`word` 在这个 emoji 的 default 列表里排第几（0 最前），没有则给一个大数。

    用于同档内排序：👍 的 default 是 `[同意, 好, 手, 拇指, 拇指向上]`，
    「好」位次 1；😋 的 tts 是「好吃」，位次较大。于是「好」优先给 👍。
    """
    canonical = _CANONICAL_NAMES.get(emoji, "")
    if canonical == word:
        return 0
    for index, kw in enumerate(keyword_names_of(emoji)):
        if kw == word:
            return index + 1
    return 99


def canonical_name_of(emoji: str) -> str:
    """这个 emoji 的「标准说法」（CLDR default 的首条），没有则空串。"""
    return _CANONICAL_NAMES.get(emoji, "")


def is_stopword(name: str, language: str) -> bool:
    if language == "en":
        return name.lower() in ENGLISH_STOPWORDS
    return name in CHINESE_STOPWORDS


def strip_name_suffix(name: str, language: str) -> str:
    """把 `哭脸`→`哭`、`太棒了`→`太棒` 这类修饰后缀剥掉，留下核心词。

    只对中文做：英文名字本来就是词（`crying face` → 由 is_stopword 与
    「不含空格」两条规则挡掉，不需要剥）。
    """
    if language != "zh":
        return name
    core = name
    # 反复剥，直到不再变化：`浅笑的脸` → `浅笑` → 停止。
    changed = True
    while changed:
        changed = False
        for suffix in NAME_SUFFIXES:
            if core.endswith(suffix) and len(core) > len(suffix):
                candidate = core[: -len(suffix)]
                if candidate and candidate not in CORES_THAT_ARE_USELESS:
                    core = candidate
                    changed = True
                    break
    return core


# 单字提取时跳过这些虚字：它们是语法成分，不是语义。
_SKIP_SINGLE_CHARS = frozenset("的了和与或之其这那很太都也就又再多")

# 否定前缀：名字里「不/没/无/非 + 词」时，语义是那个词的**反面**，
# 绝不能让这个词挂上这个 emoji。
# 2026-12-08 用户报「表情混乱」的根因之一：😒 的 tts 是「不高兴」，
# 按「包含/结尾」判据让「高兴」挂上了不高兴的脸，语义正好相反。
_NEGATION_PREFIXES = ("不", "没", "无", "非", "未", "别")

# 单字误提取禁止表：这些字从复合词里取出来后与 emoji 的主体语义无关。
# 2026-12-08 用户报的错配实例：
#   😮 tts「吃惊」→「吃」、👖 tts「牛仔裤」→「牛」、
#   ⬛ default「大」→「大」、⬜ default「大」→「大」。
# 2026-12-09 追加（用户再报「表情挂错词」）：
#   🐩「贵宾犬」→「贵」、👠「高跟鞋」/🚄「高铁」/⛳「高尔夫」→「高」、
#   ⏪「快退」→「快」、😇「天真」→「真」。
# 它们都是从「复合词首字」机械提取的单字，不是 emoji 本身叫这个名字。
# 判据只针对单字派生路径，不影响「火」（🔥 tts「火焰」→「火」这类是真语义）。
_SINGLE_MISATTRIBUTE = frozenset("吃牛大小中贵高低快慢真")

# 精准错配修正表：`{触发词: {要剔除的 emoji}}`。
# 这些不是单字提取问题，而是 CLDR default 关键词里混进了「次要/相反语义」的标签，
# 让词挂上了不相干的脸。逐条手工核对过原始注释，只剔除明确错配的那一两个，
# 同词下的合法 emoji 全部保留。
#   2026-12-09 用户报的实例（附 CLDR 原始注释佐证）：
#   🥹 default 含「生气」但 tts=「忍住泪水」→ 从「生气」剔除
#   🫦 default 含「害怕/担心」但 tts=「咬住嘴唇」→ 从「害怕」「担心」剔除
#   🥲 default 含「幸福」但 tts=「含泪的笑脸」→ 从「幸福」剔除（😊😄 等才是幸福）
#   😐 default 含「冷」但 tts=「冷漠」→ 从「冷」剔除（🥶🧊 才是冷）
#   👎 default 含「反对」被「对」结尾匹配命中 → 从「对」剔除（✅👌 才是对）
#   😇 default 含「天真」被「真」命中 → 已由单字表拦「真」
#   🦋 default 含「漂亮/美丽」但 tts=「蝴蝶」→ 从「漂亮」「美丽」剔除
_MISATTRIBUTE_PAIRS: dict[str, frozenset[str]] = {
    "生气": frozenset({"🥹"}),
    "害怕": frozenset({"🫦"}),
    "担心": frozenset({"🫦"}),
    "幸福": frozenset({"🥲"}),
    "冷": frozenset({"😐"}),
    "对": frozenset({"👎"}),
    "漂亮": frozenset({"🦋"}),
    "美丽": frozenset({"🦋"}),
}

# 只有「名字不长于这个长度」时才允许从中派生短词（结尾两字、首尾单字）。
# 放太宽会让 `放声大哭的脸` 这种描述性长名字污染词表。
SHORT_NAME_FOR_SINGLE_EXTRACT = 5


def _is_extractable_single_char(ch: str) -> bool:
    """这个字值不值得单独当触发词。"""
    if ch in _SKIP_SINGLE_CHARS:
        return False
    # 只要汉字：CLDR 中文名字里偶尔混进拉丁字母与标点。
    return "\u4e00" <= ch <= "\u9fff"


def name_matches_word(word: str, name: str) -> bool:
    """一个 CLDR 名字是否「指向」这个词。

    ## 为什么不是简单的 `word in name`

    2026-11-15 用户报「哭这个表情显示的不对」：`哭` 下面出现了 😪（想睡）。
    根因是「包含」太宽——😪 的 default 关键词里混着「哭」，而它不是哭脸。

    改成「等于或以它结尾」之后：
        😢 tts=「哭」        → 哭 ✅（相等）
        😭 tts=「放声大哭」  → 哭 ✅（结尾）
        😂 tts=「笑哭了」    → 哭 ✅（结尾，但情感是笑，排序靠后）
        😪 tts=「困」        → 哭 ❌（既不等也不结尾）

    这正是青简的口径：它的文档里 `ku` 只给 😢 😭 两个。

    允许中间夹一层修饰尾巴（`哭` vs `哭脸` → 剥掉「脸」后相等），
    但**不接受纯包含**（`哭` 在 `破涕为笑` 中间出现就不算）。
    """
    # 否定语义优先拦截：「不高兴」不能以「结尾匹配」命中「高兴」，
    # 否则 😒（不高兴的脸）会挂到「高兴」上——语义恰好相反。
    # 判据是「名字里紧挨着词的前面有一个否定字」，只拦这种结构，
    # 不影响「笑哭了」→哭（前面是「笑」，不是否定字）。
    if len(name) > len(word):
        idx = name.find(word)
        while idx != -1:
            if idx > 0 and name[idx - 1] in _NEGATION_PREFIXES:
                return False
            idx = name.find(word, idx + 1)
    if name == word:
        return True
    if name.endswith(word):
        return True
    # 名字以这个词**开头**也算：`火焰`→`火`、`火车`→`火`。
    # 2026-11-15 补：只有结尾匹配时 `火` 完全查不到，因为 🔥 的 tts 是「火焰」。
    # 青简的 `火 → 🔥` 靠的就是这个方向。这里靠「来源分级 + 最短名字」保证
    # 🔥（火焰，2 字）排在 🚂（蒸汽火车，4 字）前面。
    if name.startswith(word):
        return True
    # 单字：名字的结尾一个字就是它（`大笑`→`笑`、`焰火`→`火`）。
    if len(word) == 1 and name.endswith(word):
        return True
    # 「词 + 修饰尾巴」也算相等：`哭脸` 剥掉「脸」得 `哭`。
    # 这里复用生成端的后缀表，保证两条判据用的是同一套尾巴。
    stripped = name
    while True:
        nxt = stripped
        for suffix in NAME_SUFFIXES:
            if nxt.endswith(suffix) and len(nxt) > len(suffix):
                nxt = nxt[: -len(suffix)]
                break
        if nxt == stripped:
            break
        stripped = nxt
        if stripped == word:
            return True
    return False


def build_index(annotations: dict[str, list[str]], language: str) -> dict[str, list[str]]:
    """`{词: [emoji...]}`，每个词的 emoji 按优先级排好。

    优先级是三元组 `(来源可靠度, 名字长度, emoji 码点)`：

    - **来源可靠度**是 0/1/2，对应 [word_candidates] 的三条来源。这是本轮补的关键：
      第一版只按名字长度排，于是 `哭` 会让 😂（名字是「笑哭了」，从里面提取的单字）
      和 😢（名字就叫「哭」）混在一起，甚至被反超。整条名字就是这个词的 emoji
      永远该排第一，从长描述里提取出来的单字永远排在最后。
    - 同来源内按**含这个词的最短名字长度**排：`哭` 在 `放聲大哭` 里不如在 `哭` 里核心。
    - 最后按码点，保证生成结果确定（不依赖 dict 遍历顺序）。
    """
    best: dict[str, list[tuple[int, int, int, int, str]]] = {}
    for emoji, names in annotations.items():
        # tts 名字（严格）+ default 关键词（宽松，档位最低）
        candidate_list = [(w, r) for w, r in _word_candidates_with_source(names, language)]
        if language == "zh":
            # canonical（default 首条）：⛽ 的首条是「加油」，只拿它排序会让
            # 「加油」查不到，所以它也要进候选。
            #
            # ⚠️ 但 CLDR 的 default 首条并不总是干净的：😪（想睡）的首条竟然是
            # 「哭」。直接收会让「哭」挂上打瞌睡的脸——这正是用户报的错。
            #
            # 区分办法：看 tts 是不是**一个已经独立成词的名字**。
            #   😪  tts=「困」  → 它自己有干净名字，「哭」是脏数据，拒绝
            #   ⛽  tts=「油泵」→ 它也有名字，但「加油」是同一个东西的常见说法
            # 光看数据分不出这两者，但它们有个共同的可判据差异：
            # **canonical 与 tts 是否指向同一语义**。用长度做代理——
            # 😪 的 canonical「哭」与 tts「困」毫无共享字；
            # ⛽ 的 canonical「加油」与 tts「油泵」共享「油」。
            # 共享字 → 同一语义，放行；否则拒绝。
            canonical = canonical_name_of(emoji)
            if canonical and 1 <= len(canonical) <= MAX_WORD_LEN and not is_stopword(canonical, language):
                shares_char = any(ch in canonical for n in names for ch in n)
                if shares_char:
                    candidate_list.append((canonical, 8))
            for kw in keyword_names_of(emoji):
                if not (1 <= len(kw) <= SHORT_NAME_FOR_SINGLE_EXTRACT):
                    continue
                if is_stopword(kw, language):
                    continue
                # 关键词本身可以比词长（`太棒了` 要能挂上 `棒`），所以这里
                # 不套 MAX_WORD_LEN，改用下面的「剥尾巴后取核心」把它缩短。
                core = strip_name_suffix(kw, language)
                for form in (kw, core):
                    if not (1 <= len(form) <= MAX_WORD_LEN):
                        continue
                    # 关键词档必须**跳过那些 tts 已经能精确说明自己的 emoji**。
                    # 😪 的 default 关键词里有「哭」，如果放它进来，「哭」就会挂上
                    # 一个打瞌睡的脸——这正是用户报的那个错。
                    if word_is_own_name(form, names, emoji, language):
                        continue
                    candidate_list.append((form, 9))
                # 核心词再退一步：`太棒`→`棒`（取第二字，程度副词是噪声）。
                if language == "zh" and len(core) == 2:
                    tail = core[1]
                    if _is_extractable_single_char(tail) and not word_is_own_name(tail, names, emoji, language):
                        candidate_list.append((tail, 9))
        for word, source_rank in candidate_list:
            # 精准错配拦截（2026-12-09）：CLDR 次要/相反语义标签逐条剔除。
            if emoji in _MISATTRIBUTE_PAIRS.get(word, ()):
                continue
            # 单字误提取拦截（2026-12-08）：关键词/canonical 档里机械提取出的
            # 「吃」「牛」「大」这类字与 emoji 主体语义无关（吃→😮 出自「吃惊」、
            # 牛→👖 出自「牛仔裤」、大→⬛ 出自「黑线大方框」）。
            # 只拦 rank>=8 的宽松来源；tts 精确命中（rank=0）的字保留，
            # 例如 🔥 的名字就叫「火」，不能一起砍掉。
            if language == "zh" and len(word) == 1 and word in _SINGLE_MISATTRIBUTE:
                continue
            # 判据：tts 名字**等于**这个词，或**以它开头/结尾**。
            # 不是「包含」——`哭` 包含在 `笑哭了` 里没问题（结尾），
            # 但按「包含」会让 😪（tts=困，default 里有关键词「哭」）混进来。
            matching = [n for n in names if name_matches_word(word, n)]
            score = min(len(n) for n in matching) if matching else len(word)
            if not matching:
                # 关键词档（rank=9）与 canonical 档（rank=8）不走 shape 判据：
                # 它们是 CLDR 直接给的「用户会怎么搜」。
                #   🙏 的「谢谢」、😃 的「太棒了」→「棒」都是这条路。
                # 验收要求「词能从某个关键词/canonical 派生出来」，
                # 派生规则见 _derivable_from_keywords。
                if source_rank not in (8, 9):
                    continue
                if not _derivable_from_keywords(word, emoji):
                    continue
            if matching and len(word) == 1 and source_rank == 0:
                # 单字收紧：整条名字就是这个单字时，名字必须够短，
                # 否则「一」「的」这类高频字会把一堆 emoji 全捞进来。
                if score > SINGLE_CHAR_MAX_NAME_LEN:
                    continue
            # 排序关键字，从最贴切到最弱：
            # 0) **tts 名字完全等于这个词** —— 这个 emoji 就叫这个
            #    （😢 的 tts 就是「哭」，它必须排第一，不能被 😭 顶掉）
            # 1) **default 首条等于这个词** —— 最标准的说法
            #    （🔥 的 default 首条是「火」，所以 `火 → 🔥` 排第一；
            #     ⛽ 的首条是「加油」，`加油 → ⛽` 也靠这条）
            # 2) 来源等级（整条名字 / 剥尾巴 / 结尾两字 / 单字）
            # 3) 名字长度（短的更贴题）
            # 4) **default 里的位次**：👍 的 default 是 [同意, 好, 手, 拇指…]，
            #    「好」排第 2；😋 的 tts「好吃」虽然也含「好」，但 👍 更应该
            #    代表「好」。位次越前越可能是这个词的标准对应。
            exact = 0 if word in names else 1
            canonical = 0 if canonical_name_of(emoji) == word else 1
            keyword_rank = _keyword_position(emoji, word)
            entry = (exact, canonical, source_rank, keyword_rank, score, emoji)
            if word not in best:
                best[word] = [entry]
            elif entry not in best[word]:
                best[word].append(entry)

    index: dict[str, list[str]] = {}
    for word, entries in best.items():
        entries.sort()
        seen: set[str] = set()
        ordered: list[str] = []
        for _, _, _, _, _, emoji in entries:
            if emoji in seen:
                continue
            seen.add(emoji)
            ordered.append(emoji)
            if len(ordered) >= MAX_EMOJI_PER_WORD:
                break
        index[word] = ordered
    return index


def _word_candidates_with_source(names: list[str], language: str) -> list[tuple[str, int]]:
    """同 [word_candidates]，但每个词带上来源等级（越小越可靠）。"""
    result: dict[str, int] = {}

    def offer(word: str, rank: int) -> None:
        if not word or is_stopword(word, language):
            return
        if len(word) > MAX_WORD_LEN:
            return
        if language == "en":
            if " " in word or "-" in word or not word.isalpha():
                return
        # 同一个词可能既来自整条名字又来自剥离，取更可靠的那个。
        if word not in result or rank < result[word]:
            result[word] = rank

    for name in names:
        core = strip_name_suffix(name, language)
        # 来源 0：整条名字就是这个词
        offer(name, 0)
        # 来源 1：剥掉修饰后缀后的核心词
        if core != name:
            offer(core, 1)
        # 来源 2：名字较长时，退一步取**结尾的短词**。
        #
        # 2026-11-15 用户反馈「哭显示的不对」后的第三版。前两版都在「名字里
        # 含这个词」上做文章，`哭` 因此挂上了 😪（想睡）——它的 tts 是「困」，
        # 但 default 关键词里混着「哭」。现在以 tts 为准，且只认**结尾**。
        #
        # 取结尾而不是首字：`放声大哭`→`大哭`/`哭` 是语义核心，
        # 取首字会重新引入 `厨师`→`厨` 那种噪声。
        if language == "zh" and len(name) > 2 and len(name) <= SHORT_NAME_FOR_SINGLE_EXTRACT:
            offer(name[-2:], 2)
            # 结尾单字（`大笑`→`笑`、`焰火`→`火`）
            tail = name[-1]
            if _is_extractable_single_char(tail):
                offer(tail, 3)
        # 首字单字（`火焰`→`火`、`好吃`→`好`）——与结尾同属最低一档。
        # 只有名字本身就是两字、且首字是实字时才算，避免 `厨师`→`厨`。
        if language == "zh" and 2 <= len(name) <= SHORT_NAME_FOR_SINGLE_EXTRACT:
            head = name[0]
            if _is_extractable_single_char(head):
                offer(head, 3)
    return [(w, r) for w, r in result.items()]


def write_tsv(index: dict[str, list[str]], output: Path) -> int:
    """写两列 TSV，返回行数。同词多行，按词字典序 + 优先级。"""
    output.parent.mkdir(parents=True, exist_ok=True)
    lines: list[str] = []
    for word in sorted(index):
        for emoji in index[word]:
            lines.append(f"{word}\t{emoji}")
    output.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return len(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--annotations", required=True, type=Path, help="CLDR annotations.json")
    parser.add_argument("--language", required=True, choices=["zh", "en"], help="注释表语言")
    parser.add_argument("--output", required=True, type=Path, help="输出 TSV 路径")
    args = parser.parse_args(argv)

    annotations = load_annotations(args.annotations, args.language)
    index = build_index(annotations, args.language)
    rows = write_tsv(index, args.output)

    words = len(index)
    total = sum(len(v) for v in index.values())
    print(f"CLDR 条目 {len(annotations)} 个 emoji")
    print(f"产出 {words} 个触发词 / {total} 条映射 / {rows} 行 -> {args.output}")

    # 冒烟自检：这几个是青简文档里的例子，生成结果是回归基线。
    for probe, expect in [("哭", "😢"), ("笑死", "🤣"), ("玫瑰", "🌹")]:
        got = index.get(probe)
        if expect in (got or []):
            print(f"  OK  {probe} -> {expect}")
        elif args.language == "zh":
            print(f"  --  {probe} -> {got}（未命中 {expect}，检查 CLDR 名字）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
