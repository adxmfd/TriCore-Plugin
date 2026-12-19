#!/usr/bin/env python3
"""
TriCore Weapon-Style + Tome resource-pack generator — VANILLA ART DIRECTION (R2.6 art reset).

Goal: "this looks like another Minecraft weapon", not an RPG-mod weapon. So everything is 16x16, vanilla pixel
density, vanilla shading (3 tones, NO hard black outline), small palettes, flat 2D item art. Held "bigness"
(Greatsword/Greatbow) comes from item display transforms, never from a chunky model.

Material identity: sword styles are drawn per vanilla material (wooden/stone/iron/golden/diamond/netherite) — a
Diamond Greatsword reads as Diamond, a Netherite one as Netherite. Blade tones come from that material; the hilt is
the shared vanilla brown. Bows have no material tier (always the vanilla wooden bow) and ship real idle + pulling_0/1/2
draw frames (limbs/ string pull back like the vanilla bow). Tomes are a simple vanilla book + a small ability icon.

Emits into the EXISTING forced pack (resourcepack/TriCore-Crowns/, namespace tricore); crowns are untouched. It
first WIPES the weapon_style/ + tome/ asset subdirs so no stale files linger (rebuild, not patch). Run:
    python tools/gen_weapon_assets.py
"""
import json
import math
import os
import shutil

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, "resourcepack", "TriCore-Crowns", "assets", "tricore")

T = (0, 0, 0, 0)

# ---- vanilla-derived material blade palettes: (dark, mid, light) ----
MATERIALS = {
    "wooden":    [(101, 80, 50, 255), (143, 110, 74, 255), (178, 146, 104, 255)],
    "stone":     [(74, 74, 74, 255), (122, 122, 122, 255), (160, 160, 160, 255)],
    "iron":      [(142, 142, 142, 255), (196, 196, 196, 255), (232, 232, 232, 255)],
    "golden":    [(188, 140, 26, 255), (240, 200, 42, 255), (255, 238, 130, 255)],
    "diamond":   [(52, 158, 152, 255), (90, 214, 200, 255), (150, 238, 224, 255)],
    "netherite": [(42, 38, 42, 255), (78, 72, 74, 255), (112, 104, 108, 255)],
}
HILT_DK = (66, 45, 28, 255)
HILT = (110, 76, 45, 255)
HILT_LT = (140, 102, 62, 255)

BOW_DK = (92, 66, 40, 255)
BOW_MID = (130, 96, 58, 255)
BOW_LT = (162, 124, 80, 255)
STRING = (228, 228, 222, 255)
SHAFT = (150, 112, 74, 255)
HEAD = (205, 205, 210, 255)


def blank():
    return Image.new("RGBA", (16, 16), T)


def put(px, x, y, c):
    if 0 <= x < 16 and 0 <= y < 16 and c[3] != 0:
        px[x, y] = c


def thick_line(px, x0, y0, x1, y1, w, c):
    dx, dy = abs(x1 - x0), abs(y1 - y0)
    sx = 1 if x0 < x1 else -1
    sy = 1 if y0 < y1 else -1
    err = dx - dy
    r0 = -(w // 2)
    r1 = r0 + w
    while True:
        for ox in range(r0, r1):
            for oy in range(r0, r1):
                put(px, x0 + ox, y0 + oy, c)
        if x0 == x1 and y0 == y1:
            break
        e2 = 2 * err
        if e2 > -dy:
            err -= dy; x0 += sx
        if e2 < dx:
            err += dx; y0 += sy


def line1(px, x0, y0, x1, y1, c):
    thick_line(px, x0, y0, x1, y1, 1, c)


def perp(x0, y0, x1, y1):
    dx, dy = x1 - x0, y1 - y0
    ln = math.hypot(dx, dy) or 1.0
    return (-dy / ln, dx / ln)


# ============================================================================================================
#  SWORD family — vanilla proportions, 3-tone blade (no black outline), brown hilt, per material.
# ============================================================================================================

def draw_sword(mat, guard, tip, bw, guard_span, handle_len, curve=0.0, single_edge=False, wrapped=False):
    dk, mid, lt = mat
    im = blank(); px = im.load()
    gx, gy = guard; tx, ty = tip

    if abs(curve) > 1e-6:  # katana — gently curved spine
        pts = []
        steps = max(abs(tx - gx), abs(ty - gy)) * 2
        for i in range(steps + 1):
            t = i / steps
            x = gx + (tx - gx) * t
            y = gy + (ty - gy) * t
            nx, ny = perp(gx, gy, tx, ty)
            off = math.sin(t * math.pi) * curve
            pts.append((round(x + nx * off), round(y + ny * off)))
        for i in range(len(pts) - 1):
            a, b = pts[i], pts[i + 1]
            thick_line(px, a[0], a[1], b[0], b[1], bw, mid)
    else:
        thick_line(px, gx, gy, tx, ty, bw, mid)

    # edge shading — highlight on the upper-left cutting edge, dark on the lower-right back edge (no black)
    nx, ny = perp(gx, gy, tx, ty)
    off = bw / 2.0
    line1(px, round(gx + nx * off), round(gy + ny * off), round(tx + nx * off), round(ty + ny * off), lt)
    if not single_edge:
        line1(px, round(gx - nx * off), round(gy - ny * off), round(tx - nx * off), round(ty - ny * off), dk)
    put(px, tx, ty, lt)  # crisp point

    # guard (crossbar) — brown hilt
    gnx, gny = perp(gx, gy, tx, ty)
    for s in range(-guard_span, guard_span + 1):
        put(px, round(gx + gnx * s), round(gy + gny * s), HILT)
    put(px, round(gx + gnx * guard_span), round(gy + gny * guard_span), HILT_DK)
    put(px, round(gx - gnx * guard_span), round(gy - gny * guard_span), HILT_DK)

    # handle down toward bottom-left + pommel
    dirx, diry = gx - tx, gy - ty
    dl = math.hypot(dirx, diry) or 1
    dirx, diry = dirx / dl, diry / dl
    hx, hy = gx, gy
    for i in range(1, handle_len + 1):
        hx = round(gx + dirx * i); hy = round(gy + diry * i)
        put(px, hx, hy, HILT_DK if (wrapped and i % 2 == 0) else HILT)
        put(px, hx, hy + 1, HILT_DK)
    put(px, hx, hy, HILT_DK)          # pommel
    put(px, hx - 1, hy, HILT_DK)
    return im


SWORD_STYLES = {
    # style      guard    tip      bw span hlen  extras
    "greatsword": dict(guard=(5, 11), tip=(14, 1), bw=3, guard_span=3, handle_len=3),
    "longsword":  dict(guard=(4, 12), tip=(15, 0), bw=1, guard_span=2, handle_len=3),
    "dagger":     dict(guard=(6, 10), tip=(11, 5), bw=1, guard_span=1, handle_len=2),
    "katana":     dict(guard=(5, 11), tip=(14, 1), bw=1, guard_span=1, handle_len=4, curve=1.2,
                       single_edge=True, wrapped=True),
}


# ============================================================================================================
#  BOW family — vanilla bow language: wooden C-limb + string; real idle + pulling_0/1/2 draw frames.
# ============================================================================================================

def draw_bow(cx, top, bot, depth, limb_w, pull, arrow):
    im = blank(); px = im.load()
    # limb: arc bulging RIGHT from (cx,top) to (cx,bot), apex at cx+depth
    pts = []
    steps = (bot - top) * 2
    for i in range(steps + 1):
        t = i / steps
        y = top + (bot - top) * t
        x = cx + math.sin(t * math.pi) * depth
        pts.append((x, y))
    for i in range(len(pts) - 1):
        a, b = pts[i], pts[i + 1]
        thick_line(px, round(a[0]), round(a[1]), round(b[0]), round(b[1]), limb_w + 1, BOW_DK)
    for i in range(len(pts) - 1):
        a, b = pts[i], pts[i + 1]
        thick_line(px, round(a[0]), round(a[1]), round(b[0]), round(b[1]), limb_w, BOW_MID)
    # light on the outer (right) edge of the limb
    for (x, y) in pts:
        put(px, round(x) + (limb_w // 2) + 1 if False else round(x), round(y), BOW_MID)
    put(px, cx, top, BOW_LT); put(px, cx, bot, BOW_LT)  # tips

    if pull <= 0:
        line1(px, cx, top, cx, bot, STRING)              # idle: straight string
    else:
        mid_y = (top + bot) // 2
        nock = cx - pull                                 # string pulled back to the left
        line1(px, cx, top, nock, mid_y, STRING)
        line1(px, cx, bot, nock, mid_y, STRING)
        if arrow:
            line1(px, nock, mid_y, min(15, cx + depth + 2), mid_y, SHAFT)
            put(px, min(15, cx + depth + 2), mid_y, HEAD)     # arrowhead
            put(px, nock, mid_y - 1, STRING); put(px, nock, mid_y + 1, STRING)  # fletching
    return im


BOW_STYLES = {
    # style      cx top bot depth limb_w
    "shortbow": dict(cx=10, top=5, bot=11, depth=3, limb_w=1),
    "longbow":  dict(cx=10, top=2, bot=14, depth=3, limb_w=1),
    "greatbow": dict(cx=9,  top=1, bot=15, depth=4, limb_w=2),
}
# draw states: idle (no pull), then progressive pull + arrow
BOW_FRAMES = {"": (0, False), "_pulling_0": (2, True), "_pulling_1": (4, True), "_pulling_2": (6, True)}


# ============================================================================================================
#  TOMES — a simple vanilla book + a small ability icon (consistent family).
# ============================================================================================================

COVER = (150, 110, 70, 255)
COVER_DK = (110, 78, 48, 255)
PAGES = (222, 210, 180, 255)
PAGES_DK = (188, 174, 140, 255)


def _icon(shape):
    if shape == "crack":     # Groundbreaker — a downward impact crack
        return (232, 150, 60, 255), [(0, -2), (0, -1), (-1, 0), (0, 1), (1, 1), (0, 2)]
    if shape == "slash":     # Cleave — a diagonal slash
        return (235, 236, 240, 255), [(-2, 2), (-1, 1), (0, 0), (1, -1), (2, -2)]
    if shape == "impact":    # Sunder — a small broken star
        return (214, 216, 224, 255), [(0, -2), (0, 2), (-2, 0), (2, 0), (-1, -1), (1, 1)]
    if shape == "arrows":    # Volley — several small right-chevrons
        return (150, 210, 236, 255), [(-2, -1), (-1, 0), (-2, 1), (0, -1), (1, 0), (0, 1), (2, -1), (3, 0), (2, 1)]
    return (235, 235, 235, 255), [(0, 0)]


def draw_tome(shape):
    im = blank(); px = im.load()
    for y in range(2, 14):                    # cover
        for x in range(4, 13):
            put(px, x, y, COVER)
    for x in range(4, 13):                     # top/bottom trim
        put(px, x, 2, COVER_DK); put(px, x, 13, COVER_DK)
    for y in range(2, 14):                      # spine (left) + page edge (right)
        put(px, 4, y, COVER_DK)
        put(px, 12, y, PAGES)
    for y in range(3, 13, 2):
        put(px, 12, y, PAGES_DK)
    col, pts = _icon(shape)
    cx, cy = 8, 8
    for (dx, dy) in pts:
        put(px, cx + dx, cy + dy, col)
    return im


TOMES = {"groundbreaker": "crack", "cleave": "slash", "sunder": "impact", "volley": "arrows"}


# ============================================================================================================
#  Display transforms — modest, vanilla-plausible. Only override slots we scale; gui/ground/fixed inherit.
# ============================================================================================================

GREATSWORD_DISPLAY = {
    "thirdperson_righthand": {"rotation": [0, -90, 55], "translation": [0, 5.0, 0.5], "scale": [1.25, 1.25, 1.25]},
    "thirdperson_lefthand": {"rotation": [0, 90, -55], "translation": [0, 5.0, 0.5], "scale": [1.25, 1.25, 1.25]},
    "firstperson_righthand": {"rotation": [0, -90, 25], "translation": [1.13, 4.0, 1.13], "scale": [0.95, 0.95, 0.95]},
    "firstperson_lefthand": {"rotation": [0, 90, -25], "translation": [1.13, 4.0, 1.13], "scale": [0.95, 0.95, 0.95]},
}
DAGGER_DISPLAY = {
    "thirdperson_righthand": {"rotation": [0, -90, 55], "translation": [0, 3.0, 0.5], "scale": [0.78, 0.78, 0.78]},
    "thirdperson_lefthand": {"rotation": [0, 90, -55], "translation": [0, 3.0, 0.5], "scale": [0.78, 0.78, 0.78]},
    "firstperson_righthand": {"rotation": [0, -90, 25], "translation": [1.13, 2.6, 1.13], "scale": [0.6, 0.6, 0.6]},
    "firstperson_lefthand": {"rotation": [0, 90, -25], "translation": [1.13, 2.6, 1.13], "scale": [0.6, 0.6, 0.6]},
}
MELEE_DISPLAY = {"greatsword": GREATSWORD_DISPLAY, "dagger": DAGGER_DISPLAY}
GREATBOW_DISPLAY = {
    "thirdperson_righthand": {"rotation": [-80, 260, -40], "translation": [-1, -3, 3.0], "scale": [1.3, 1.3, 1.3]},
    "thirdperson_lefthand": {"rotation": [-80, -280, 40], "translation": [-1, -3, 3.0], "scale": [1.3, 1.3, 1.3]},
}


def model_handheld(tex, display=None):
    m = {"parent": "minecraft:item/handheld", "textures": {"layer0": tex}}
    if display:
        m["display"] = display
    return m


def model_bow(tex, display=None):
    m = {"parent": "minecraft:item/bow", "textures": {"layer0": tex}}
    if display:
        m["display"] = display
    return m


def model_generated(tex):
    return {"parent": "minecraft:item/generated", "textures": {"layer0": tex}}


def item_simple(model):
    return {"model": {"type": "minecraft:model", "model": model}}


def item_bow(base):
    return {"model": {
        "type": "minecraft:condition", "property": "minecraft:using_item",
        "on_false": {"type": "minecraft:model", "model": base},
        "on_true": {
            "type": "minecraft:range_dispatch", "property": "minecraft:use_duration", "scale": 0.05,
            "fallback": {"type": "minecraft:model", "model": base + "_pulling_0"},
            "entries": [
                {"threshold": 0.65, "model": {"type": "minecraft:model", "model": base + "_pulling_1"}},
                {"threshold": 0.9, "model": {"type": "minecraft:model", "model": base + "_pulling_2"}},
            ],
        }}}


def wipe(*rels):
    for rel in rels:
        p = os.path.join(ASSETS, rel)
        if os.path.isdir(p):
            shutil.rmtree(p)


def write_png(rel, img):
    p = os.path.join(ASSETS, "textures", "item", rel + ".png")
    os.makedirs(os.path.dirname(p), exist_ok=True); img.save(p)


def write_json(kind, rel, data):
    p = os.path.join(ASSETS, kind, rel + ".json")
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2)


def main():
    # ART RESET (2026-09-19): Weapon Styles reverted to VANILLA item visuals — the custom sword/bow models were
    # REMOVED so they can never appear (WeaponStyleService no longer sets any weapon-style item_model). This
    # generator now emits ONLY the Tome book icons. We still WIPE the weapon_style/ asset dirs so no stale custom
    # models linger in the pack. The sword/bow drawing helpers above are retained (unused) for reference only.
    wipe("textures/item/weapon_style", "textures/item/tome",
         "models/item/weapon_style", "models/item/tome",
         "items/weapon_style", "items/tome")

    n = 0
    for name, shape in TOMES.items():
        img = draw_tome(shape)
        base = f"tome/{name}"
        write_png(base, img)
        write_json("models", "item/" + base, model_generated("tricore:item/" + base))
        write_json("items", base, item_simple("tricore:item/" + base))
        n += 1

    print(f"Wiped weapon_style/* (Styles are vanilla-visual now). Generated {n} Tome book icons: {list(TOMES)}")


if __name__ == "__main__":
    main()
