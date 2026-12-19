#!/usr/bin/env python3
"""
Validate + package the NEW unified TriCore resource pack (resourcepack/TriCore-Pack/) and refresh the
Geyser/Bedrock item mapping.

VALIDATION (fails the build on any error — so a missing-model can never ship):
  - pack.mcmeta present at the pack root, valid JSON, carries pack.pack_format.
  - no unintended assets/minecraft/ override.
  - every assets/tricore/items/*.json parses; no duplicate item-definition id.
  - every model ref inside an item-definition resolves: a tricore:* model must exist on disk;
    a minecraft:* model is assumed valid (vanilla passthrough / base model).
  - every assets/tricore/models/**/*.json parses; no duplicate model id; every texture ref resolves
    (tricore:* texture must exist on disk; minecraft:* assumed valid).
  - REQUIRED custom families are present: 6 crowns + 6 keys (owner 2026-09-21: ONLY crowns + keys are textured;
    reward chests, tome icons and boss uniques render as their vanilla base and are NOT required in the pack).
  - CROSS-CHECK against the Java source: every id the code assigns a non-null tricore:<id> item-model to has a
    pack item-definition. After the 2026-09-26 vanilla-appearance pass ONLY dungeon Keys carry a model
    (CanonItems keyItem()); mat()/classItem()/enchantBook()/vanillaMat()/rune/stone defs, boss uniques and
    null-model tomes all carry model=null and render vanilla, so they are correctly NOT required in the pack.

PACKAGING:
  - zips resourcepack/TriCore-Pack/ (pack.mcmeta at the zip root) -> dist/TriCore-Pack-ResourcePack.zip,
    prints file count, size and SHA1.
  - writes dist/geyser_custom_mappings/tricore_pack.json (crowns + keys) and removes any stale, superseded
    tricore_crowns.json in the same folder (avoids duplicate Geyser registrations).

Run:  python tools/pack_tricore_pack.py
"""
import hashlib
import json
import os
import re
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PACK_DIR = os.path.join(ROOT, "resourcepack", "TriCore-Pack")
ASSETS = os.path.join(PACK_DIR, "assets", "tricore")
OUT_ZIP = os.path.join(ROOT, "dist", "TriCore-Pack-ResourcePack.zip")
GEYSER_OUT = os.path.join(ROOT, "dist", "geyser_custom_mappings", "tricore_pack.json")

CANON_ITEMS = os.path.join(ROOT, "src", "main", "java", "com", "tricore", "item", "CanonItems.java")
CANON_TOMES = os.path.join(ROOT, "src", "main", "java", "com", "tricore", "rpg", "tome", "CanonTomes.java")

# Owner 2026-09-21: ONLY crowns + keys carry custom art. Reward chests, tome icons and boss uniques render as their
# vanilla base (model=null in code), so they are NOT required families and ship no pack item-definition.
CROWNS = ["gold", "diamond", "netherite", "emerald", "amethyst", "copper"]
KEYS = ["key_blank", "key_crypt", "key_infested", "key_ember", "key_sculk", "key_void"]

errors = []
warnings = []


def rel(p):
    return os.path.relpath(p, ROOT).replace("\\", "/")


def load_json(path):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception as e:
        errors.append(f"invalid JSON: {rel(path)} — {e}")
        return None


def tricore_path(ref, kind):
    """kind='models' or 'textures'; returns the on-disk path for a tricore:* ref, or None for other namespaces."""
    ns, _, path = ref.partition(":")
    if ns != "tricore":
        return None
    ext = ".json" if kind == "models" else ".png"
    return os.path.join(ASSETS, kind, path + ext)


def walk_model_refs(node, sink):
    if isinstance(node, dict):
        for k, v in node.items():
            if k == "model" and isinstance(v, str):
                sink.append(v)
            else:
                walk_model_refs(v, sink)
    elif isinstance(node, list):
        for v in node:
            walk_model_refs(v, sink)


def item_def_ids():
    """Relative item-definition ids present in the pack (e.g. 'crown_gold', 'tome/cleave')."""
    ids = set()
    items_dir = os.path.join(ASSETS, "items")
    for base, _, files in os.walk(items_dir):
        for fn in files:
            if fn.endswith(".json"):
                p = os.path.join(base, fn)
                ids.add(os.path.relpath(p, items_dir).replace("\\", "/")[:-5])
    return ids


def parse_code_model_ids():
    """The set of ids the Java code assigns a non-null tricore:<id> item-model to (source of truth). After the
    2026-09-26 vanilla-appearance pass this is ONLY the dungeon Keys (CanonItems.keyItem(...)) — every other loot
    def carries model=null and renders vanilla with no pack entry."""
    ids = set()
    try:
        with open(CANON_ITEMS, "r", encoding="utf-8") as f:
            src = f.read()
        # reg.register(keyItem("key_id", ...  — the ONLY CanonItems helper that assigns a tricore:<id> item-model.
        for m in re.finditer(r'reg\.register\(\s*keyItem\(\s*"([a-z0-9_]+)"', src):
            ids.add(m.group(1))
    except OSError as e:
        warnings.append(f"could not read CanonItems.java for cross-check: {e}")
    # Boss uniques carry model=null (owner 2026-09-21: only keys are textured) — they render as their vanilla base
    # weapon and need no pack item-definition, so they are intentionally NOT cross-checked.
    try:
        with open(CANON_TOMES, "r", encoding="utf-8") as f:
            src = f.read()
        # tome("tome_id", "Name", "tricore:<model-path>", ...): only tomes with a non-null tricore model need a
        # pack item-definition. A null-model tome renders as its vanilla base and is correctly NOT required.
        # The captured model path (e.g. 'tome/sunder') IS the pack item-definition id, so it's checked directly.
        for m in re.finditer(r'tome\(\s*"[a-z0-9_]+"\s*,\s*"[^"]*"\s*,\s*"tricore:([a-z0-9_/]+)"', src):
            ids.add(m.group(1))
    except OSError as e:
        warnings.append(f"could not read CanonTomes.java for cross-check: {e}")
    return ids


def validate():
    # 0. pack.mcmeta at root
    mcmeta = os.path.join(PACK_DIR, "pack.mcmeta")
    if not os.path.isfile(mcmeta):
        errors.append("pack.mcmeta MISSING at pack root")
    else:
        data = load_json(mcmeta)
        if data is not None and not (data.get("pack") or {}).get("pack_format"):
            errors.append("pack.mcmeta has no pack.pack_format")

    # 1. vanilla-namespace override guard
    if os.path.isdir(os.path.join(PACK_DIR, "assets", "minecraft")):
        errors.append("assets/minecraft/ present — the pack must not override vanilla assets")

    present = item_def_ids()

    # 2. required custom families present (owner 2026-09-21: ONLY crowns + keys are textured; reward chests, tomes
    #    and boss uniques now render vanilla via model=null and are correctly absent from the pack)
    required = ([f"crown_{c}" for c in CROWNS] + KEYS)
    for rid in required:
        if rid not in present:
            errors.append(f"REQUIRED custom item-definition missing: items/{rid}.json")
    # crown chain extras (equipment + textures)
    for c in CROWNS:
        for kind in [f"equipment/crown_{c}.json",
                     f"textures/item/crown_{c}.png",
                     f"textures/entity/equipment/humanoid/crown_{c}.png"]:
            if not os.path.exists(os.path.join(ASSETS, kind)):
                errors.append(f"crown asset missing: {rel(os.path.join(ASSETS, kind))}")

    # 3. cross-check the code's non-null model ids against the pack
    for cid in parse_code_model_ids():
        if cid not in present:
            errors.append(f"code assigns item-model 'tricore:{cid}' but pack has no items/{cid}.json "
                          f"(would render as missing-model)")

    # 4. every item-definition parses; model refs resolve; no dup ids
    items_dir = os.path.join(ASSETS, "items")
    seen = set()
    for base, _, files in os.walk(items_dir):
        for fn in files:
            if not fn.endswith(".json"):
                continue
            p = os.path.join(base, fn)
            iid = os.path.relpath(p, items_dir).replace("\\", "/")[:-5]
            if iid in seen:
                errors.append(f"duplicate item-definition id: {iid}")
            seen.add(iid)
            data = load_json(p)
            if data is None:
                continue
            refs = []
            walk_model_refs(data.get("model", {}), refs)
            if not refs:
                errors.append(f"items/{iid}.json declares no model")
            for r in refs:
                mp = tricore_path(r, "models")
                if mp is not None and not os.path.exists(mp):
                    errors.append(f"items/{iid}.json references missing model '{r}' -> {rel(mp)}")

    # 5. every model parses; textures resolve; no dup ids
    models_dir = os.path.join(ASSETS, "models")
    seen_m = set()
    for base, _, files in os.walk(models_dir):
        for fn in files:
            if not fn.endswith(".json"):
                continue
            p = os.path.join(base, fn)
            mid = os.path.relpath(p, models_dir).replace("\\", "/")[:-5]
            if mid in seen_m:
                errors.append(f"duplicate model id: {mid}")
            seen_m.add(mid)
            data = load_json(p)
            if data is None:
                continue
            for _, tex in (data.get("textures") or {}).items():
                tp = tricore_path(tex, "textures")
                if tp is not None and not os.path.exists(tp):
                    errors.append(f"models/{mid}.json references missing texture '{tex}' -> {rel(tp)}")


def package():
    os.makedirs(os.path.dirname(OUT_ZIP), exist_ok=True)
    files = []
    for base, _, fns in os.walk(PACK_DIR):
        for fn in fns:
            files.append(os.path.join(base, fn))
    files.sort()
    # ZIP-root layout guard: pack.mcmeta must be at the archive root
    if not any(os.path.relpath(f, PACK_DIR).replace("\\", "/") == "pack.mcmeta" for f in files):
        errors.append("pack.mcmeta would not be at the zip root")
        return None
    # Deterministic archive: fixed entry timestamps + sorted order so the SHA1 depends only on content
    # (regenerating the pack yields a byte-identical zip the lead can verify against).
    with zipfile.ZipFile(OUT_ZIP, "w", zipfile.ZIP_DEFLATED) as z:
        for f in files:
            arc = os.path.relpath(f, PACK_DIR).replace("\\", "/")
            zi = zipfile.ZipInfo(arc, date_time=(2020, 1, 1, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o644 << 16
            with open(f, "rb") as fh:
                z.writestr(zi, fh.read())
    sha1 = hashlib.sha1()
    with open(OUT_ZIP, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            sha1.update(chunk)
    return os.path.getsize(OUT_ZIP), sha1.hexdigest(), len(files)


def geyser_entry(bedrock_id, model, name, icon, handheld, stack, extra=None):
    e = {
        "bedrock_identifier": "geyser_custom:" + bedrock_id,
        "model": "tricore:" + model,
        "display_name": name,
        "bedrock_options": {
            "icon": icon,
            "allow_offhand": True,
            "display_handheld": handheld,
            "creative_category": "items",
            "creative_group": "",
        },
        "components": {"minecraft:max_stack_size": stack},
    }
    if extra:
        e["bedrock_options"].update(extra.get("bedrock_options", {}))
        e["components"].update(extra.get("components", {}))
    return e


def write_geyser():
    crown_extra = {
        "bedrock_options": {"display_handheld": False, "protection_value": 0,
                            "creative_category": "equipment", "creative_group": "itemGroup.name.helmet"},
        "components": {"minecraft:equippable": {"slot": "head"}, "minecraft:max_stack_size": 1},
    }
    crown_names = {c: c.capitalize() + " Crown" for c in CROWNS}
    key_names = {"key_blank": "Blank Dungeon Key", "key_crypt": "Crypt Key", "key_infested": "Infested Key",
                 "key_ember": "Ember Key", "key_sculk": "Sculk Key", "key_void": "Void Key"}
    # Owner 2026-09-21: ONLY crowns + keys carry custom art. Reward chests, tomes and boss uniques render as their
    # vanilla base (chest / enchanted book / netherite sword / bow / shield) on Bedrock too, so they need no mapping.
    mapping = {
        "format_version": "2",
        "items": {
            "minecraft:paper": [
                geyser_entry("crown_" + c, "crown_" + c, crown_names[c], "tricore_crown_" + c, False, 1, crown_extra)
                for c in CROWNS
            ],
            "minecraft:tripwire_hook": [
                geyser_entry(k, k, key_names[k], "tricore_" + k, False, 64) for k in KEYS
            ],
        },
    }
    out_dir = os.path.dirname(GEYSER_OUT)
    os.makedirs(out_dir, exist_ok=True)
    # Remove the superseded per-family mapping: tricore_pack.json unifies crowns + keys + chests (+ boss uniques),
    # so a lingering tricore_crowns.json would double-register the same bedrock_identifiers if an admin copied the
    # whole folder into Geyser (duplicate-definition errors).
    stale = os.path.join(out_dir, "tricore_crowns.json")
    if os.path.exists(stale):
        os.remove(stale)
    with open(GEYSER_OUT, "w", encoding="utf-8", newline="\n") as f:
        json.dump(mapping, f, indent=2)
        f.write("\n")
    n = sum(len(v) for v in mapping["items"].values())
    return n


if __name__ == "__main__":
    validate()
    for w in warnings:
        print("WARN:", w)
    if errors:
        print("VALIDATION FAILED:")
        for e in errors:
            print("  -", e)
        sys.exit(1)
    print("Validation OK: mcmeta, item/model/texture refs, required families, code<->pack cross-check, no dup ids.")
    result = package()
    if result is None or errors:
        for e in errors:
            print("  -", e)
        sys.exit(1)
    size, sha1, n = result
    print(f"Packed {n} files -> {rel(OUT_ZIP)}")
    print(f"  size: {size} bytes")
    print(f"  sha1: {sha1}")
    ge = write_geyser()
    print(f"Geyser mapping -> {rel(GEYSER_OUT)} ({ge} custom items)")
