#!/usr/bin/env python3
"""
Author the 6 dungeon KEY textures (16x16) for TriCore-Pack.

Design (owner reference 2026-09-21): a carved stone HEAD with two glowing EYES atop a metal HANDLE that bends
into an L-shaped key BIT. It is an ORIGINAL silhouette inspired by the reference (not a copy), RECOLOURED per
dungeon to the canon key colours: crypt=cyan, infested=lime, ember=orange, sculk=teal, void=purple, blank=iron.

Writes the 6 PNGs into the pack, and (when run directly) a scaled preview montage to build/key-preview.png.
Imported by gen_tricore_pack.py (which calls write_keys(dst_item_texture_dir)).
"""
import os
from PIL import Image

# --- per-dungeon accent (the key's identity colour) ------------------------------------------------
ACCENTS = {
    "key_crypt":    (74, 214, 210),   # cyan
    "key_infested": (123, 214, 75),   # lime
    "key_ember":    (255, 122, 46),   # ember orange
    "key_sculk":    (28, 176, 158),   # teal
    "key_void":     (162, 96, 214),   # purple
    "key_blank":    (150, 156, 168),  # iron / neutral
}

WHITE = (236, 239, 244)
INK = (22, 20, 28)


def _mix(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3))


def _rgba(c, a=255):
    return (c[0], c[1], c[2], a)


# Silhouette spans (x0..x1 inclusive) per row -------------------------------------------------------
HEAD = {1: (6, 9), 2: (5, 10), 3: (5, 10), 4: (5, 10), 5: (5, 10), 6: (6, 9)}
SHAFT_ROWS = range(7, 13)          # x7,x8
BIT = {13: (6, 8), 14: (5, 8), 15: (5, 6)}
EYES = [(6, 3), (6, 4), (9, 3), (9, 4)]


def _fill_pixels():
    """The set of solid (non-transparent) pixels forming the key silhouette."""
    pts = set()
    for y, (x0, x1) in HEAD.items():
        for x in range(x0, x1 + 1):
            pts.add((x, y))
    for y in SHAFT_ROWS:
        pts.add((7, y)); pts.add((8, y))
    for y, (x0, x1) in BIT.items():
        for x in range(x0, x1 + 1):
            pts.add((x, y))
    return pts


def draw_key(accent):
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    fill = _fill_pixels()

    # palette derived from the accent
    head_mid = _mix(accent, (92, 94, 104), 0.50)     # desaturated "carved stone" body
    head_light = _mix(head_mid, WHITE, 0.42)
    head_dark = _mix(head_mid, INK, 0.45)
    handle_mid = _mix(accent, (58, 60, 70), 0.38)    # metal shaft
    handle_light = _mix(handle_mid, WHITE, 0.38)
    handle_dark = _mix(handle_mid, INK, 0.42)
    eye = _mix(accent, WHITE, 0.62)                  # bright glowing eye (pops even on a same-hue head)
    eye_core = _mix(eye, WHITE, 0.5)                  # hot inner glint
    outline = _mix(INK, accent, 0.18)

    def put(x, y, c):
        if 0 <= x < 16 and 0 <= y < 16:
            img.putpixel((x, y), _rgba(c))

    # 1) outline: any empty 4-neighbour of a solid pixel
    for (x, y) in fill:
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            n = (x + dx, y + dy)
            if n not in fill:
                put(n[0], n[1], outline)

    # 2) head body with top-left light / bottom-right shade
    for y, (x0, x1) in HEAD.items():
        for x in range(x0, x1 + 1):
            c = head_mid
            if y <= 2 or x == x0:
                c = head_light
            if y >= 5 or x == x1:
                c = head_dark
            put(x, y, c)

    # 3) shaft (left column light, right column shade)
    for y in SHAFT_ROWS:
        put(7, y, handle_light if y % 2 == 0 else handle_mid)
        put(8, y, handle_dark)

    # 4) bit / L-foot
    for y, (x0, x1) in BIT.items():
        for x in range(x0, x1 + 1):
            c = handle_mid
            if x == x0:
                c = handle_light
            if y >= 14:
                c = handle_dark
            put(x, y, c)

    # 5) glowing eyes (drawn last, over the head) - bright rim with a hot upper glint
    for (x, y) in EYES:
        put(x, y, eye)
    put(6, 3, eye_core)
    put(9, 3, eye_core)

    return img


def write_keys(dst_item_dir):
    os.makedirs(dst_item_dir, exist_ok=True)
    for kid, accent in ACCENTS.items():
        draw_key(accent).save(os.path.join(dst_item_dir, kid + ".png"))
    return list(ACCENTS)


def _preview(path):
    scale, pad = 14, 2
    w = len(ACCENTS) * (16 * scale + pad) + pad
    montage = Image.new("RGBA", (w, 16 * scale + 2 * pad), (40, 42, 48, 255))
    x = pad
    for kid, accent in ACCENTS.items():
        big = draw_key(accent).resize((16 * scale, 16 * scale), Image.NEAREST)
        montage.alpha_composite(big, (x, pad))
        x += 16 * scale + pad
    os.makedirs(os.path.dirname(path), exist_ok=True)
    montage.save(path)
    print("preview ->", path)


if __name__ == "__main__":
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    _preview(os.path.join(root, "build", "key-preview.png"))
