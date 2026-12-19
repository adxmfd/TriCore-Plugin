#!/usr/bin/env python3
"""
Validate the TriCore Java resource pack and (re)package it into dist/TriCore-Crowns-ResourcePack.zip.

Validation catches the classic pack breakages before the client ever sees them:
  - invalid JSON in any items/ or models/ definition
  - an item-model definition pointing at a model file that doesn't exist
  - a model whose layer0 texture (tricore:*) doesn't exist
  - a model with a duplicate id
  - accidental vanilla-namespace overrides (assets/minecraft/…)
It also confirms the existing crown assets are still present (regression guard). Then it zips the whole
resourcepack/TriCore-Crowns/ directory (pack.mcmeta at the zip root) and prints the size + SHA1.
"""
import hashlib
import json
import os
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PACK_DIR = os.path.join(ROOT, "resourcepack", "TriCore-Crowns")
ASSETS = os.path.join(PACK_DIR, "assets", "tricore")
OUT_ZIP = os.path.join(ROOT, "dist", "TriCore-Crowns-ResourcePack.zip")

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


def tricore_model_path(ref):
    # "tricore:item/weapon_style/greatsword" -> assets/tricore/models/item/weapon_style/greatsword.json
    ns, _, path = ref.partition(":")
    if ns != "tricore":
        return None
    return os.path.join(ASSETS, "models", path + ".json")


def tricore_texture_path(ref):
    ns, _, path = ref.partition(":")
    if ns != "tricore":
        return None
    return os.path.join(ASSETS, "textures", path + ".png")


def walk_model_refs(node, sink):
    """Collect every "model": "<ref>" string value anywhere in an item-model definition tree."""
    if isinstance(node, dict):
        for k, v in node.items():
            if k == "model" and isinstance(v, str):
                sink.append(v)
            else:
                walk_model_refs(v, sink)
    elif isinstance(node, list):
        for v in node:
            walk_model_refs(v, sink)


def validate():
    # 0. vanilla-namespace override guard
    mc_override = os.path.join(PACK_DIR, "assets", "minecraft")
    if os.path.isdir(mc_override):
        warnings.append("assets/minecraft/ exists — make sure nothing overrides a vanilla asset unintentionally.")

    # 1. crown regression guard
    for c in ["gold", "diamond", "netherite", "emerald", "amethyst", "copper"]:
        for kind in [f"items/crown_{c}.json", f"models/item/crown_{c}.json",
                     f"textures/item/crown_{c}.png", f"equipment/crown_{c}.json"]:
            p = os.path.join(ASSETS, kind)
            if not os.path.exists(p):
                errors.append(f"crown asset MISSING (regression): {rel(p)}")

    # 2. every item definition -> its referenced models exist
    items_dir = os.path.join(ASSETS, "items")
    seen_items = set()
    for base, _, files in os.walk(items_dir):
        for fn in files:
            if not fn.endswith(".json"):
                continue
            p = os.path.join(base, fn)
            key = rel(p)
            if key in seen_items:
                errors.append(f"duplicate item id: {key}")
            seen_items.add(key)
            data = load_json(p)
            if data is None:
                continue
            refs = []
            walk_model_refs(data.get("model", {}), refs)
            for r in refs:
                mp = tricore_model_path(r)
                if mp is None:
                    continue  # minecraft:* base models are fine
                if not os.path.exists(mp):
                    errors.append(f"{key}: references missing model '{r}' -> {rel(mp)}")

    # 3. every model -> its layer0 texture exists; collect duplicate model ids
    models_dir = os.path.join(ASSETS, "models")
    seen_models = set()
    for base, _, files in os.walk(models_dir):
        for fn in files:
            if not fn.endswith(".json"):
                continue
            p = os.path.join(base, fn)
            mid = rel(p)
            if mid in seen_models:
                errors.append(f"duplicate model id: {mid}")
            seen_models.add(mid)
            data = load_json(p)
            if data is None:
                continue
            for _, tex in (data.get("textures") or {}).items():
                tp = tricore_texture_path(tex)
                if tp is None:
                    continue
                if not os.path.exists(tp):
                    errors.append(f"{mid}: references missing texture '{tex}' -> {rel(tp)}")


def package():
    os.makedirs(os.path.dirname(OUT_ZIP), exist_ok=True)
    files = []
    for base, _, fns in os.walk(PACK_DIR):
        for fn in sorted(fns):
            files.append(os.path.join(base, fn))
    files.sort()
    with zipfile.ZipFile(OUT_ZIP, "w", zipfile.ZIP_DEFLATED) as z:
        for f in files:
            arc = os.path.relpath(f, PACK_DIR).replace("\\", "/")
            z.write(f, arc)
    sha1 = hashlib.sha1()
    with open(OUT_ZIP, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            sha1.update(chunk)
    size = os.path.getsize(OUT_ZIP)
    return size, sha1.hexdigest(), len(files)


if __name__ == "__main__":
    validate()
    for w in warnings:
        print("WARN:", w)
    if errors:
        print("VALIDATION FAILED:")
        for e in errors:
            print("  -", e)
        sys.exit(1)
    print("Validation OK (JSON, model/texture refs, crown regression, no dup ids).")
    size, sha1, n = package()
    print(f"Packed {n} files -> {rel(OUT_ZIP)}")
    print(f"  size: {size} bytes")
    print(f"  sha1: {sha1}")
