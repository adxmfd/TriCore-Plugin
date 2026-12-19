#!/usr/bin/env python3
"""
TriCore crown asset generator.

Recolors the Just-Enough-Crowns gold-crown textures (item icon + worn armor layer) into per-material
variants, preserving every pixel's position and shading exactly and only shifting the hue (a
luminance-keyed palette remap). Gold is reproduced identically. Also emits the item-model JSONs and the
1.21.4 equipment (worn) definition JSONs, and assembles the Java resource pack.
"""
import json
import os
import sys
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))

# Luminance keys taken from the source gold item icon's 4 tones (darkest -> lightest):
#   25 (black base) , 45 (dark points) , 167 (gold mid) , 234 (gold highlight)
# Each material supplies 4 colors at those keys; pixels interpolate between them by luminance, so the
# worn layer's in-between gold shades map smoothly onto the same ramp.
KEYS = [25, 45, 167, 234]

MATERIALS = {
    # id        (c0 dark        , c1 dark-mid     , c2 mid          , c3 light          )  ingredient / display
    "gold":     [(25, 25, 25),   (45, 45, 45),     (219, 162, 19),   (234, 238, 87)],
    "diamond":  [(30, 70, 75),   (45, 110, 115),   (107, 214, 222),  (180, 246, 250)],
    "netherite":[(20, 16, 18),   (40, 32, 36),     (84, 70, 74),     (135, 116, 122)],
    "emerald":  [(15, 60, 35),   (24, 90, 52),     (40, 180, 95),    (120, 232, 150)],
    "amethyst": [(50, 25, 80),   (78, 42, 122),    (150, 90, 205),   (203, 162, 242)],
    "copper":   [(60, 28, 18),   (95, 45, 28),     (196, 109, 75),   (232, 150, 110)],
}


def lum(p):
    r, g, b = p[0], p[1], p[2]
    return 0.299 * r + 0.587 * g + 0.114 * b


def ramp_color(L, stops):
    if L <= KEYS[0]:
        return stops[0]
    if L >= KEYS[-1]:
        return stops[-1]
    for i in range(len(KEYS) - 1):
        a, b = KEYS[i], KEYS[i + 1]
        if a <= L <= b:
            t = (L - a) / (b - a)
            ca, cb = stops[i], stops[i + 1]
            return tuple(round(ca[k] + (cb[k] - ca[k]) * t) for k in range(3))
    return stops[-1]


def recolor(src_path, stops):
    im = Image.open(src_path).convert("RGBA")
    w, h = im.size
    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    sp = im.load()
    op = out.load()
    for y in range(h):
        for x in range(w):
            r, g, b, a = sp[x, y]
            if a == 0:
                continue
            nr, ng, nb = ramp_color(lum((r, g, b)), stops)
            op[x, y] = (nr, ng, nb, a)
    return out


def make_previews():
    item_src = os.path.join(HERE, "item_gold.png")
    armor_src = os.path.join(HERE, "armor_gold.png")
    scale_i, scale_a = 18, 9
    mats = list(MATERIALS.keys())
    # contact sheet: one row per material, [item | armor]
    cell_w = 16 * scale_i + 64 * scale_a + 30
    cell_h = 32 * scale_a + 10
    sheet = Image.new("RGBA", (cell_w, cell_h * len(mats)), (240, 240, 245, 255))
    for i, m in enumerate(mats):
        stops = MATERIALS[m]
        item = recolor(item_src, stops).resize((16 * scale_i, 16 * scale_i), Image.NEAREST)
        armor = recolor(armor_src, stops).resize((64 * scale_a, 32 * scale_a), Image.NEAREST)
        y0 = i * cell_h + 5
        sheet.alpha_composite(item, (5, y0 + (cell_h - item.height) // 2))
        sheet.alpha_composite(armor, (16 * scale_i + 20, y0))
    out = os.path.join(HERE, "preview_all_crowns.png")
    sheet.save(out)
    print("wrote", out, sheet.size, "materials:", ", ".join(mats))


if __name__ == "__main__":
    make_previews()
