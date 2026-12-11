# -*- coding: utf-8 -*-
"""zinnia 识别的 PC 离线复刻：Features::read 精确移植 + 全模型打分。

用法：
    from offline import OfflineRecognizer, normalize
    rec = OfflineRecognizer('app/src/main/assets/handwriting/handwriting-zh_CN.model')
    scores = rec.score(strokes, width=300, height=300)   # strokes 已归一化坐标
    # 或直接喂原始坐标再归一化：
    results = rec.rank(raw_strokes, target='写', nbest=10)
"""
import math
import struct
from bisect import bisect_left

MODEL_PATH = "app/src/main/assets/handwriting/handwriting-zh_CN.model"

# ---- 与 feature.cpp 逐行对应的特征提取 ----
ERROR_THRESHOLD = 0.001
MAX_PAIRS = 50


def _basic_features(first, last):
    """makeBasicFeature：12 个特征，index 偏移 1..12。"""
    fx, fy = first
    lx, ly = last
    feats = {}
    feats[1] = 10 * math.dist(first, last)
    feats[2] = math.atan2(ly - fy, lx - fx)
    feats[3] = 10 * (fx - 0.5)
    feats[4] = 10 * (fy - 0.5)
    feats[5] = 10 * (lx - 0.5)
    feats[6] = 10 * (ly - 0.5)
    feats[7] = math.atan2(fy - 0.5, fx - 0.5)
    feats[8] = math.atan2(ly - 0.5, lx - 0.5)
    feats[9] = 10 * math.dist(first, (0.5, 0.5))
    feats[10] = 10 * math.dist(last, (0.5, 0.5))
    feats[11] = 5 * (lx - fx)
    feats[12] = 5 * (ly - fy)
    return feats


def _minimum_distance_sq(stroke, lo, hi):
    """minimum_distance：返回最大点偏离与线段 (first,last) 的距离平方及最远点下标。"""
    if lo == hi:
        return 0.0, lo
    fx, fy = stroke[lo]
    lx, ly = stroke[hi]
    a = lx - fx
    b = ly - fy
    c = ly * fx - lx * fy
    best, best_i = -1.0, lo
    for i in range(lo, hi):
        x, y = stroke[i]
        d = abs(a * y - b * x + c)
        if d > best:
            best, best_i = d, i
    denom = a * a + b * b
    return best * best / denom, best_i


def _get_vertex(stroke, lo, hi, node_id, pairs):
    """getVertex：Douglas-Peucker 式二分，pair 存到二叉堆下标。"""
    while len(pairs) <= node_id:
        pairs.append(None)
    pairs[node_id] = (lo, hi)
    dist, best = _minimum_distance_sq(stroke, lo, hi)
    if dist > ERROR_THRESHOLD:
        _get_vertex(stroke, lo, best, node_id * 2 + 1, pairs)
        _get_vertex(stroke, best, hi, node_id * 2 + 2, pairs)


def extract_features(strokes_norm):
    """strokes_norm: [[(x01,y01),...],...] 已除以 width/height 的 [0,1] 坐标。"""
    feats = {0: 1.0}
    prev_last = None
    for sid, stroke in enumerate(strokes_norm):
        if len(stroke) == 0:
            raise ValueError("empty stroke")
        pairs = []
        _get_vertex(stroke, 0, len(stroke) - 1, 0, pairs)
        base = sid * 1000
        for i, pair in enumerate(pairs[:MAX_PAIRS + 1]):
            if pair is None:
                continue
            lo, hi = pair
            if lo == hi:
                continue
            for k, v in _basic_features(stroke[lo], stroke[hi]).items():
                feats[base + 20 * i + k] = v
        if prev_last is not None:
            for k, v in _basic_features(prev_last, stroke[0]).items():
                feats[100000 + sid * 1000 + k] = v
        prev_last = stroke[-1]
    n = len(strokes_norm)
    feats[2000000] = float(n)
    feats[2000000 + n] = 10.0
    return dict(sorted(feats.items()))


class OfflineRecognizer:
    def __init__(self, path=MODEL_PATH):
        data = open(path, "rb").read()
        magic, version, size = struct.unpack_from("<III", data, 0)
        assert (magic ^ 0xef71821) == len(data), "bad magic"
        self.entries = []  # (char, bias, indices[], values[])
        off = 12
        for _ in range(size):
            name = data[off:off + 16].rstrip(b"\x00").decode("utf-8")
            off += 16
            (bias,) = struct.unpack_from("<f", data, off)
            off += 4
            idx, vals = [], []
            while True:
                i, v = struct.unpack_from("<if", data, off)
                off += 8
                if i == -1:
                    break
                idx.append(i)
                vals.append(v)
            self.entries.append((name, bias, idx, vals))
        self.by_char = {name: (bias, idx, vals) for name, bias, idx, vals in self.entries}

    def score_all(self, strokes_norm):
        """返回 {char: score}。strokes_norm 为 [0,1] 坐标。"""
        x = extract_features(strokes_norm)
        x_idx = list(x.keys())
        x_val = [x[i] for i in x_idx]
        out = {}
        for name, bias, idx, vals in self.entries:
            s = bias
            for i, v in zip(idx, vals):
                p = bisect_left(x_idx, i)
                if p < len(x_idx) and x_idx[p] == i:
                    s += v * x_val[p]
            out[name] = s
        return out

    def rank(self, raw_strokes, width, height, normalize_fn, nbest=10, target=None):
        """raw_strokes: 画布坐标；normalize_fn: 调用方传入归一化函数。"""
        norm = normalize_fn(raw_strokes, width, height)
        s01 = [[(x / width, y / height) for x, y in s] for s in norm]
        scores = self.score_all(s01)
        ordered = sorted(scores.items(), key=lambda kv: -kv[1])
        results = [(i, ch, s) for i, (ch, s) in enumerate(ordered[:nbest])]
        if target:
            for i, (ch, s) in enumerate(ordered):
                if ch == target:
                    return results, (i, s)
        return results, None
