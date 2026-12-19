#!/usr/bin/env python3
"""
Builds the Bedrock/Geyser side for TriCore crowns:
  1. A Geyser custom-item mapping (maps java minecraft:paper + custom_model_data -> a Bedrock wearable helmet
     with the crown icon), for plugins/Geyser-Spigot/custom_mappings/.
  2. A Bedrock resource pack (.mcpack) providing the crown icons + a simple worn attachable per material,
     for plugins/Geyser-Spigot/packs/.
Run from tmp_crown/ after gen_pack.py (needs the recoloured icons in the Java pack).
"""
import json, os, shutil, uuid, zipfile
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
JAVA_PACK = os.path.join(REPO, "resourcepack", "TriCore-Crowns", "assets", "tricore", "textures")
BP = os.path.join(REPO, "resourcepack", "TriCore-Crowns-Bedrock")
DIST = os.path.join(REPO, "dist")
NS_UUID = uuid.UUID("6f1c9a20-0000-4c00-9c00-7269636f7265")  # stable namespace so re-runs keep the same UUIDs

CMD = {"gold": 3910001, "diamond": 3910002, "netherite": 3910003,
       "emerald": 3910004, "amethyst": 3910005, "copper": 3910006}
PRETTY = {"gold": "Gold", "diamond": "Diamond", "netherite": "Netherite",
          "emerald": "Emerald", "amethyst": "Amethyst", "copper": "Copper"}


def w(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(obj, f, indent=2)


def main():
    if os.path.isdir(BP):
        shutil.rmtree(BP)
    os.makedirs(BP, exist_ok=True)
    os.makedirs(DIST, exist_ok=True)

    # ---- 1. Geyser custom-item mapping (v2 "definition" format) --------------------------------------
    # This Geyser build uses ItemMappingsReader_v2: each entry is a *definition* keyed by the base Java
    # item and matched on the item's `minecraft:item_model` component (unique per crown -> no predicate
    # needed), mapped to a distinct Bedrock item. The legacy flat format (name/wearable/armor_type/...)
    # is rejected by this reader with "key 'bedrock_identifier' is required but was not present".
    items = []
    for m in CMD:
        items.append({
            "bedrock_identifier": f"geyser_custom:crown_{m}",   # MUST match the attachable identifier
            "model": f"tricore:crown_{m}",                      # matches the Java item_model component
            "display_name": f"{PRETTY[m]} Crown",
            "bedrock_options": {
                "icon": f"tricore_crown_{m}",                   # shorthand in item_texture.json
                "allow_offhand": True,
                "display_handheld": False,
                "protection_value": 0,      # armor is applied server-side (Geyser relays the Java attributes)
                "creative_category": "equipment",
                "creative_group": "itemGroup.name.helmet",
            },
            "components": {
                "minecraft:equippable": {"slot": "head"},       # wearable in the helmet slot on Bedrock
                "minecraft:max_stack_size": 1,                  # Bedrock can't wear stackable items
            },
        })
    mapping = {"format_version": "2", "items": {"minecraft:paper": items}}
    w(os.path.join(DIST, "geyser_custom_mappings", "tricore_crowns.json"), mapping)

    # ---- 2. Bedrock resource pack -----------------------------------------------------------------
    header_uuid = str(uuid.uuid5(NS_UUID, "header"))
    module_uuid = str(uuid.uuid5(NS_UUID, "module"))
    w(os.path.join(BP, "manifest.json"), {
        "format_version": 2,
        "header": {
            "name": "TriCore Crowns",
            "description": "Crown items for Bedrock players (via Geyser).",
            "uuid": header_uuid,
            "version": [1, 0, 0],
            "min_engine_version": [1, 21, 0],
        },
        "modules": [{"type": "resources", "uuid": module_uuid, "version": [1, 0, 0]}],
    })

    # item_texture.json — maps the Geyser `icon` names to PNG paths
    tex_data = {f"tricore_crown_{m}": {"textures": f"textures/items/crown_{m}"} for m in CMD}
    w(os.path.join(BP, "textures", "item_texture.json"), {
        "resource_pack_name": "tricore_crowns",
        "texture_name": "atlas.items",
        "texture_data": tex_data,
    })

    # copy the recoloured icons in, + pack icon
    for m in CMD:
        src = os.path.join(JAVA_PACK, "item", f"crown_{m}.png")
        dst = os.path.join(BP, "textures", "items", f"crown_{m}.png")
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copyfile(src, dst)
        # worn texture too (for the attachable), copied under a bedrock-friendly path
        wsrc = os.path.join(JAVA_PACK, "entity", "equipment", "humanoid", f"crown_{m}.png")
        wdst = os.path.join(BP, "textures", "models", "armor", f"crown_{m}.png")
        os.makedirs(os.path.dirname(wdst), exist_ok=True)
        shutil.copyfile(wsrc, wdst)
    # pack icon = the gold crown, scaled up
    Image.open(os.path.join(JAVA_PACK, "item", "crown_gold.png")).convert("RGBA") \
        .resize((128, 128), Image.NEAREST).save(os.path.join(BP, "pack_icon.png"))

    # A simple worn attachable per material: renders the worn armor texture on the vanilla helmet slot.
    # (Best-effort: uses the built-in armor geometry so it at least shows the crown's colours on the head.
    #  A bespoke 3D crown geometry can replace this after an in-game Bedrock test.)
    for m in CMD:
        w(os.path.join(BP, "attachables", f"crown_{m}.json"), {
            "format_version": "1.10.0",
            "minecraft:attachable": {
                "description": {
                    # Must match Geyser's runtime item id, which is geyser_custom:<name> (name has no namespace
                    # in the mapping), NOT tricore: — otherwise the worn attachable never binds on Bedrock.
                    "identifier": f"geyser_custom:crown_{m}",
                    "materials": {"default": "armor", "enchanted": "armor_enchanted"},
                    "textures": {
                        "default": f"textures/models/armor/crown_{m}",
                        "enchanted": "textures/misc/enchanted_item_glint"
                    },
                    "geometry": {"default": "geometry.humanoid.armor.helmet"},
                    "render_controllers": ["controller.render.armor"]
                }
            }
        })

    # zip .mcpack
    mcpack = os.path.join(DIST, "TriCore-Crowns-Bedrock.mcpack")
    if os.path.exists(mcpack):
        os.remove(mcpack)
    with zipfile.ZipFile(mcpack, "w", zipfile.ZIP_DEFLATED) as z:
        for root, _, files in os.walk(BP):
            for fn in files:
                full = os.path.join(root, fn)
                z.write(full, os.path.relpath(full, BP))
    print("Geyser mapping ->", os.path.join(DIST, "geyser_custom_mappings", "tricore_crowns.json"))
    print("Bedrock pack   ->", BP)
    print("mcpack         ->", mcpack, os.path.getsize(mcpack), "bytes")


if __name__ == "__main__":
    main()
