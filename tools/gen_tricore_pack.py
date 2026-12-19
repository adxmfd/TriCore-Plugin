#!/usr/bin/env python3
"""
Author the NEW unified TriCore resource pack: resourcepack/TriCore-Pack/.

This is the *generator* (run once / idempotent). Owner rule (2026-09-26, reaffirming 2026-09-21): ONLY the
dungeon Keys + Crowns carry custom textures; EVERY other dungeon reward renders as its plain vanilla base. It:
  1. copies the TriCore-Crowns crown art, REGENERATES the 6 dungeon keys with recoloured custom textures
     (gen_keys.write_keys), and prunes the copied reward-chest + tome custom art,
  2. writes pack.mcmeta at the pack root (pack_format reused from TriCore-Crowns, which renders correctly).

The result is a pack that contains ONLY the crown + key assets. Every other CanonItems def now carries
model=null in code (materials, boss hearts, class templates, enchant-upgrade books, utilities, reward chests,
tier templates, tomes, boss uniques), so with `CustomItemFactory` applying an item_model only when a def declares
one, those items render as their vanilla base with NO item_model component and therefore need NO pack entry at all
— they render correctly even against a pack that ships nothing but keys + crowns. (Historically these items each
carried a `tricore:<id>` item_model that forced a vanilla-passthrough pack entry; that stale model assignment was
removed from CanonItems on 2026-09-26, so no passthroughs are generated any more — see VANILLA_PASSTHROUGH below.)

Run:  python tools/gen_tricore_pack.py
Then: python tools/pack_tricore_pack.py   (validate + zip + geyser mapping)
"""
import glob
import json
import os
import shutil
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from gen_keys import write_keys  # noqa: E402  (author the 6 recoloured dungeon keys)

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC_PACK = os.path.join(ROOT, "resourcepack", "TriCore-Crowns")
DST_PACK = os.path.join(ROOT, "resourcepack", "TriCore-Pack")
DST_ASSETS = os.path.join(DST_PACK, "assets", "tricore")

PACK_FORMAT = 88            # reuse the value the working crowns pack ships (crowns render, so this is correct)
PACK_MIN, PACK_MAX = 88, 120


# --------------------------------------------------------------------------- helpers
def write_json(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(data, f, indent=2)
        f.write("\n")


def item_def(model_ref):
    return {"model": {"type": "minecraft:model", "model": model_ref}}


# --------------------------------------------------------------------------- vanilla passthroughs
# EMPTY by design (2026-09-26). Every non-key/non-crown CanonItems def now carries model=null, so it has NO
# item_model component and renders as its plain vanilla base with no pack entry — a passthrough would be dead
# weight. Keys (the only textured loot family) are authored with real recoloured textures by gen_keys.write_keys,
# and crowns come from the copied TriCore-Crowns art; neither is a passthrough. Leave this empty unless some future
# def legitimately needs an item_model pointed at a vanilla base without shipping its own texture.
VANILLA_PASSTHROUGH = {}


# --------------------------------------------------------------------------- build steps
def copy_crowns():
    """Copy every existing TriCore-Crowns asset verbatim (crowns + keys + chests + tome icons). The non-key custom
    art is pruned afterwards by prune_non_key_custom() — only crowns + (regenerated) keys survive."""
    if os.path.isdir(DST_ASSETS):
        shutil.rmtree(DST_ASSETS)
    shutil.copytree(os.path.join(SRC_PACK, "assets", "tricore"), DST_ASSETS)


def prune_non_key_custom():
    """Owner rule: ONLY the dungeon Keys + Crowns carry custom textures. Drop the copied reward-chest + tome custom art
    (they carry model=null in CanonItems/CanonTomes and render as their vanilla base). Boss uniques are model=null too
    and are simply never generated. Crowns + keys stay. Every other loot def (mats/utils/books/templates) also carries
    model=null (no item_model component) and therefore renders vanilla with NO pack entry — no passthrough is generated."""
    items = os.path.join(DST_ASSETS, "items")
    models = os.path.join(DST_ASSETS, "models", "item")
    texs = os.path.join(DST_ASSETS, "textures", "item")
    # reward chests (flat files: reward_chest_*.{json,png})
    for base in (items, models, texs):
        for f in glob.glob(os.path.join(base, "reward_chest_*")):
            os.remove(f)
    # tomes (nested tome/ subdirs under items / models/item / textures/item)
    for base in (items, models, texs):
        d = os.path.join(base, "tome")
        if os.path.isdir(d):
            shutil.rmtree(d)


def gen_passthroughs():
    for iid, vanilla in VANILLA_PASSTHROUGH.items():
        # item-model points straight at the vanilla base model -> renders identical to vanilla, no texture needed.
        write_json(os.path.join(DST_ASSETS, "items", iid + ".json"),
                   item_def("minecraft:item/" + vanilla))


def write_mcmeta():
    write_json(os.path.join(DST_PACK, "pack.mcmeta"), {
        "pack": {
            "pack_format": PACK_FORMAT,
            "supported_formats": {"min_inclusive": PACK_MIN, "max_inclusive": PACK_MAX},
            "description": "TriCore Pack — crowns & dungeon keys (everything else renders vanilla)",
        }
    })


def main():
    copy_crowns()
    keys = write_keys(os.path.join(DST_ASSETS, "textures", "item"))  # redesigned, recoloured dungeon keys
    prune_non_key_custom()                                           # drop chest + tome custom art (now vanilla)
    gen_passthroughs()
    write_mcmeta()
    n_items = sum(len(fs) for _, _, fs in os.walk(os.path.join(DST_ASSETS, "items")))
    print(f"Generated resourcepack/TriCore-Pack/ ({n_items} item definitions):")
    print(f"  custom art   : crowns + {len(keys)} recoloured keys ({', '.join(keys)})")
    print(f"  passthroughs : {len(VANILLA_PASSTHROUGH)} vanilla-render item defs")
    print("  vanilla now  : reward chests, tomes, boss uniques (model=null, no custom texture)")


if __name__ == "__main__":
    main()
