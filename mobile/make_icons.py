# -*- coding: utf-8 -*-
"""生成 App 图标（PWA / iOS / Android Launcher）。

    python make_icons.py

输出：
    ../web/icon-180.png   iOS 主屏图标
    ../web/icon-192.png   PWA
    ../web/icon-512.png   PWA（含 maskable 安全区）
    android/app/src/main/res/mipmap-*/ic_launcher.png   Android 各密度
"""

import os

from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
WEB = os.path.abspath(os.path.join(HERE, "..", "web"))
RES = os.path.join(HERE, "android", "app", "src", "main", "res")

BRAND_TOP = (99, 91, 255)
BRAND_BOTTOM = (49, 46, 129)
WHITE = (255, 255, 255)

SS = 4  # 超采样倍数，边缘更平滑


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def draw_icon(size, rounded=True, padding_ratio=0.0):
    """画一枚图标。padding_ratio 用于 maskable 图标留安全边距。"""
    S = size * SS
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    # 背景：竖向渐变（逐行画）
    radius = int(S * 0.22) if rounded else 0
    for y in range(S):
        d.line([(0, y), (S, y)], fill=lerp(BRAND_TOP, BRAND_BOTTOM, y / max(1, S - 1)))
    if rounded:
        mask = Image.new("L", (S, S), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=radius, fill=255)
        img.putalpha(mask)

    # 前景日历（留出 padding）
    pad = S * padding_ratio
    box = [pad + S * 0.20, pad + S * 0.24, S - pad - S * 0.20, S - pad - S * 0.20]
    w = int(S * 0.042)

    # 外框
    d.rounded_rectangle(box, radius=int(S * 0.05), outline=WHITE, width=w)
    # 顶部横线
    top_line_y = box[1] + (box[3] - box[1]) * 0.22
    d.line([(box[0], top_line_y), (box[2], top_line_y)], fill=WHITE, width=w)
    # 两个挂钩
    hook_top = box[1] - S * 0.075
    for hx in (box[0] + (box[2] - box[0]) * 0.22, box[0] + (box[2] - box[0]) * 0.78):
        d.line([(hx, hook_top), (hx, box[1] + S * 0.03)], fill=WHITE, width=w)

    # 几个"课程块"
    cw = (box[2] - box[0]) * 0.20
    ch = (box[3] - box[1]) * 0.16
    x0 = box[0] + (box[2] - box[0]) * 0.12
    y0 = box[1] + (box[3] - box[1]) * 0.42
    gapx = (box[2] - box[0]) * 0.14
    gapy = (box[3] - box[1]) * 0.14
    for row, alpha in ((0, 235), (1, 140)):
        for col in range(2 if row == 0 else 1):
            x = x0 + col * (cw + gapx)
            y = y0 + row * (ch + gapy)
            d.rounded_rectangle(
                [x, y, x + cw, y + ch],
                radius=int(S * 0.012),
                fill=(255, 255, 255, alpha),
            )

    return img.resize((size, size), Image.LANCZOS)


def save(img, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path, "PNG", optimize=True)
    print(f"  {os.path.relpath(path, HERE):58} {os.path.getsize(path):>7,} B")


def main():
    print("Web / iOS:")
    save(draw_icon(180, rounded=False), os.path.join(WEB, "icon-180.png"))
    save(draw_icon(192, rounded=False), os.path.join(WEB, "icon-192.png"))
    # maskable 需要安全区，前景缩小一点
    save(draw_icon(512, rounded=False, padding_ratio=0.06),
         os.path.join(WEB, "icon-512.png"))

    print("Android launcher:")
    densities = {
        "mdpi": 48, "hdpi": 72, "xhdpi": 96,
        "xxhdpi": 144, "xxxhdpi": 192,
    }
    for name, px in densities.items():
        save(draw_icon(px, rounded=True),
             os.path.join(RES, f"mipmap-{name}", "ic_launcher.png"))
        save(draw_icon(px, rounded=True),
             os.path.join(RES, f"mipmap-{name}", "ic_launcher_round.png"))

    print("\n完成。")


if __name__ == "__main__":
    main()
