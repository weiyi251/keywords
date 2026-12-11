# -*- coding: utf-8 -*-
"""手写识别调参驱动：在 PC 上复刻 Kotlin 归一化管线，经 adb 探针批量测排名。

用法：python tune.py
依赖：emulator-5554 上已推 /data/local/tmp/{zinnia_probe,handwriting-zh_CN.model}
"""
import math
import subprocess
import sys

ADB = r"C:/Users/lenovo/tools/android-dev/android-sdk/platform-tools/adb.exe"
SERIAL = "emulator-5554"
PROBE = "/data/local/tmp/zinnia_probe"
MODEL = "/data/local/tmp/handwriting-zh_CN.model"

SIDE = 256
MARGIN = 12
MAX_UPSCALE = 2.0
SPACING = 8.0
MIN_PTS = 4
MAX_PTS = 40


def normalize(strokes, side=SIDE, margin=MARGIN, cap=MAX_UPSCALE, spacing=SPACING,
              min_pts=MIN_PTS, max_pts=MAX_PTS):
    """复刻 HandwritingStrokes.prepareForRecognition。strokes: [[(x,y),...],...]"""
    pts = [p for s in strokes for p in s]
    xs = [p[0] for p in pts]
    ys = [p[1] for p in pts]
    min_x, max_x, min_y, max_y = min(xs), max(xs), min(ys), max(ys)
    cx, cy = (min_x + max_x) / 2.0, (min_y + max_y) / 2.0
    ex, ey = max_x - min_x, max_y - min_y
    usable = side - margin * 2
    sx = 0.0 if ex == 0 else min(usable / ex, cap)
    sy = 0.0 if ey == 0 else min(usable / ey, cap)
    mid = side / 2.0
    mapped = [[(mid if sx == 0 else mid + (x - cx) * sx,
                mid if sy == 0 else mid + (y - cy) * sy) for x, y in s] for s in strokes]

    out_strokes = []
    for s in mapped:
        s = smooth(s)
        s = resample(s, spacing, min_pts, max_pts)
        out_strokes.append([(int(round(x)), int(round(y))) for x, y in s])
    return out_strokes


def smooth(stroke):
    if len(stroke) < 3:
        return list(stroke)
    out = [stroke[0]]
    for i in range(1, len(stroke) - 1):
        px, py = stroke[i - 1]
        x, y = stroke[i]
        nx, ny = stroke[i + 1]
        out.append(((px + x + nx) / 3.0, (py + y + ny) / 3.0))
    out.append(stroke[-1])
    return out


def resample(stroke, spacing, min_pts, max_pts):
    if len(stroke) < 2:
        return list(stroke)
    segs = [math.dist(stroke[i], stroke[i + 1]) for i in range(len(stroke) - 1)]
    total = sum(segs)
    if total <= 0:
        return [stroke[0], stroke[-1]]
    count = max(min_pts, min(max_pts, int(round(total / spacing))))
    out = [stroke[0]]
    seg = 0
    consumed = 0.0
    for k in range(1, count - 1):
        target = total * k / (count - 1)
        while seg < len(segs) - 1 and consumed + segs[seg] < target:
            consumed += segs[seg]
            seg += 1
        span = segs[seg]
        t = 0.0 if span <= 0 else (target - consumed) / span
        (x1, y1), (x2, y2) = stroke[seg], stroke[seg + 1]
        out.append((x1 + (x2 - x1) * t, y1 + (y2 - y1) * t))
    out.append(stroke[-1])
    return out


def probe(strokes, width=256, height=256, nbest=30):
    """喂给探针，返回 [(rank, char, score)]。strokes 已是归一化后的坐标。"""
    lines = [f"{width} {height}"]
    for sid, s in enumerate(strokes):
        for x, y in s:
            lines.append(f"{sid} {x} {y}")
    data = "\n".join(lines) + "\n"
    cmd = [ADB, "-s", SERIAL, "shell", f"{PROBE} {MODEL} {nbest}"]
    result = subprocess.run(cmd, input=data.encode(), capture_output=True, timeout=60)
    out = []
    for line in result.stdout.decode("utf-8", "replace").splitlines():
        parts = line.split()
        if len(parts) >= 2 and parts[0].isdigit():
            out.append((int(parts[0]), parts[1], float(parts[2]) if len(parts) > 2 else 0.0))
    return out


def rank_of(results, target):
    for rank, ch, score in results:
        if ch == target:
            return rank, score
    return None, None


def report(name, target, results):
    rank, score = rank_of(results, target)
    top = " ".join(f"{i}:{ch}" for i, ch, _ in results[:8])
    if rank is None:
        print(f"[{name}] 「{target}」不在前 {len(results)}：{top}")
    else:
        print(f"[{name}] 「{target}」第 {rank + 1} 名 (score={score:.3f})：{top}")


# ---------------------------------------------------------------- 标准笔迹定义
# 300×300 训练框形态：笔画平滑、字撑满框
XIE_300 = [
    [(60, 40), (70, 62), (82, 85), (95, 105)],                                    # 点
    [(30, 140), (90, 138), (150, 134), (210, 131), (262, 130), (276, 148), (285, 165)],  # 横钩
    [(75, 185), (125, 182), (175, 180), (225, 178)],                              # 横
    [(77, 187), (79, 215), (82, 232), (120, 230), (170, 227), (220, 225), (238, 224),
     (242, 250), (245, 278), (230, 262)],                                         # 竖折折钩
    [(35, 282), (110, 279), (185, 277), (265, 276)],                              # 底横
]

WANG_300 = [
    [(40, 60), (150, 56), (255, 52)],
    [(55, 140), (150, 137), (245, 134)],
    [(148, 58), (150, 140), (152, 250)],
    [(35, 252), (150, 248), (262, 244)],
]

SHUI_300 = [
    [(150, 30), (148, 120), (146, 200), (150, 258), (132, 244)],                  # 竖钩
    [(120, 95), (95, 120), (60, 158), (55, 185), (75, 175)],                      # 横撇
    [(105, 160), (85, 200), (60, 240)],                                           # 撇
    [(110, 170), (150, 205), (195, 240)],                                         # 捺
]


def place(strokes_300, scale, dx, dy, canvas_w, canvas_h):
    """把 300 框笔迹缩放平移到画布上（模拟用户书写位置/大小差异）。"""
    return [[(x * scale + dx, y * scale + dy) for x, y in s] for s in strokes_300]


def main():
    print("== 基准：训练形态直接喂（300×300 框）==")
    report("写·原样300框", "写", probe(XIE_300, 300, 300))
    report("王·原样300框", "王", probe(WANG_300, 300, 300))
    report("水·原样300框", "水", probe(SHUI_300, 300, 300))

    print("\n== 用户形态：写小/写偏（画布 1066×595）==")
    for scale, dx, dy, tag in [(0.9, 300, 100, "中等居中"),
                               (0.6, 380, 180, "小偏右上"),
                               (1.2, 60, 30, "大偏左")]:
        raw = place(XIE_300, scale, dx, dy, 1066, 595)
        report(f"写·{tag}·原始坐标", "写", probe(raw, 1066, 595))
        report(f"写·{tag}·归一化", "写", probe(normalize(raw)))

    print("\n== 归一化参数扫描（写·小偏右上）==")
    raw = place(XIE_300, 0.6, 380, 180, 1066, 595)
    for cap in (1.5, 2.0, 3.0, 10.0):
        for spacing in (6.0, 8.0, 12.0):
            r = probe(normalize(raw, cap=cap, spacing=spacing))
            rank, score = rank_of(r, "写")
            print(f"cap={cap} spacing={spacing}: 写={rank + 1 if rank is not None else '未入前30'}")


if __name__ == "__main__":
    main()
