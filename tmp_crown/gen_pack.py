#!/usr/bin/env python3
"""
Builds the TriCore Crowns Java resource pack from the JEC gold-crown source textures:
recolours the item icon + worn (humanoid) layer per material and emits all model / item-definition /
equipment JSONs, then zips the pack. Run from tmp_crown/ (needs item_gold.png + armor_gold.png here).
"""
import json, os, shutil, zipfile
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
OUT = os.path.join(REPO, "resourcepack", "TriCore-Crowns")
DIST = os.path.join(REPO, "dist")

KEYS = [25, 45, 167, 234]
MATERIALS = {
    "gold":      [(25, 25, 25),   (45, 45, 45),   (219, 162, 19),  (234, 238, 87)],
    "diamond":   [(30, 70, 75),   (45, 110, 115), (107, 214, 222), (180, 246, 250)],
    "netherite": [(20, 16, 18),   (40, 32, 36),   (84, 70, 74),    (135, 116, 122)],
    "emerald":   [(15, 60, 35),   (24, 90, 52),   (40, 180, 95),   (120, 232, 150)],
    "amethyst":  [(50, 25, 80),   (78, 42, 122),  (150, 90, 205),  (203, 162, 242)],
    "copper":    [(60, 28, 18),   (95, 45, 28),   (196, 109, 75),  (232, 150, 110)],
}
# Bedrock/Geyser mapping data: java base item is minecraft:paper + this custom_model_data (matches CrownManager).
CMD = {"gold": 3910001, "diamond": 3910002, "netherite": 3910003,
       "emerald": 3910004, "amethyst": 3910005, "copper": 3910006}


def lum(p):
    return 0.299 * p[0] + 0.587 * p[1] + 0.114 * p[2]


def ramp(L, stops):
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


def recolor(src, stops):
    im = Image.open(src).convert("RGBA")
    out = Image.new("RGBA", im.size, (0, 0, 0, 0))
    sp, op = im.load(), out.load()
    for y in range(im.height):
        for x in range(im.width):
            r, g, b, a = sp[x, y]
            if a == 0:
                continue
            nr, ng, nb = ramp(lum((r, g, b)), stops)
            op[x, y] = (nr, ng, nb, a)
    return out


def w(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


def main():
    if os.path.isdir(OUT):
        shutil.rmtree(OUT)
    os.makedirs(OUT, exist_ok=True)
    ns = os.path.join(OUT, "assets", "tricore")

    # Format 88 = this server's resource pack version (from version.json resource_major on MC/Paper 26.2).
    w(os.path.join(OUT, "pack.mcmeta"), json.dumps({
        "pack": {
            "pack_format": 88,
            "supported_formats": {"min_inclusive": 88, "max_inclusive": 120},
            "description": "TriCore Crowns — custom crown items"
        }
    }, indent=2))

    for m, stops in MATERIALS.items():
        # textures
        item_png = os.path.join(ns, "textures", "item", f"crown_{m}.png")
        os.makedirs(os.path.dirname(item_png), exist_ok=True)
        recolor(os.path.join(HERE, "item_gold.png"), stops).save(item_png)
        worn_png = os.path.join(ns, "textures", "entity", "equipment", "humanoid", f"crown_{m}.png")
        os.makedirs(os.path.dirname(worn_png), exist_ok=True)
        recolor(os.path.join(HERE, "armor_gold.png"), stops).save(worn_png)
        # held model (flat icon, like the original JEC crown model)
        w(os.path.join(ns, "models", "item", f"crown_{m}.json"), json.dumps({
            "parent": "minecraft:item/generated",
            "textures": {"layer0": f"tricore:item/crown_{m}"}
        }, indent=2))
        # 1.21.4 item definition (what the item_model component points at)
        w(os.path.join(ns, "items", f"crown_{m}.json"), json.dumps({
            "model": {"type": "minecraft:model", "model": f"tricore:item/crown_{m}"}
        }, indent=2))
        # worn (equippable asset) definition
        w(os.path.join(ns, "equipment", f"crown_{m}.json"), json.dumps({
            "layers": {"humanoid": [{"texture": f"tricore:crown_{m}"}]}
        }, indent=2))

    # zip it
    os.makedirs(DIST, exist_ok=True)
    zip_path = os.path.join(DIST, "TriCore-Crowns-ResourcePack.zip")
    if os.path.exists(zip_path):
        os.remove(zip_path)
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as z:
        for root, _, files in os.walk(OUT):
            for fn in files:
                full = os.path.join(root, fn)
                z.write(full, os.path.relpath(full, OUT))
    # count
    n = sum(len(files) for _, _, files in os.walk(OUT))
    print(f"Java pack -> {OUT}  ({n} files)")
    print(f"Zip       -> {zip_path}  ({os.path.getsize(zip_path)} bytes)")
    print("materials:", ", ".join(MATERIALS))


if __name__ == "__main__":
    main()
