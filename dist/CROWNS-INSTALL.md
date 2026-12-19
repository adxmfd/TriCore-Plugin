# TriCore Crowns — install guide

Adds craftable, wearable **crowns** in 6 materials (gold, diamond, netherite, emerald, amethyst, copper).
Every crown is a helmet-slot cosmetic that grants **+2.5 armor and +1 toughness** — the material is purely
visual. The plugin side ships in **TriCore 3.5.0**; the custom *look* needs the resource pack(s) below.

## In-game

- **Craft**: put the material in a crown shape (default: two points on top, a solid band below):
  ```
  M _ M
  M M M
  ```
  where `M` = gold ingot / diamond / netherite ingot / emerald / amethyst shard / copper ingot.
- **Wear**: right-click the crown (or drag it into the helmet slot). It gives +2.5 armor, +1 toughness.
- **Admin**: `/crown give <material> [player]`, `/crown list`, `/crown reload`
  (perm `tricore.crown.admin`; anyone can `/crown list` with `tricore.crown.use`).
- Config lives under `crowns:` in `config.yml` (armor, toughness, recipe shape, use-item-models).

Without any resource pack the crowns still work and give armor — they just look like a plain item.

---

## 1) Java players — server resource pack

File: **`TriCore-Crowns-ResourcePack.zip`**
SHA1: `4f7e2d5172ad25a0f115ecde28d9605aea48102d`

**If you already run a server resource pack**, merge the contents of `resourcepack/TriCore-Crowns/assets/`
into your pack (the `assets/tricore/...` folder) and re-zip — nothing overwrites vanilla.

**If you don't have one yet**, host this zip at a URL the players' clients can reach (any static host, or a
file-host link) and point `server.properties` at it:
```properties
resource-pack=https://YOUR-HOST/TriCore-Crowns-ResourcePack.zip
resource-pack-sha1=4f7e2d5172ad25a0f115ecde28d9605aea48102d
resource-pack-required=false
```
Then restart (or `/minecraft:reload`). `resource-pack=` MUST be a URL — Paper can't serve a local file
directly, so upload the zip somewhere first. (If the pack shows "incompatible", bump `pack_format` in
`pack.mcmeta` to your client's number; a wide `supported_formats` range is already set.)

---

## 2) Bedrock players — Geyser

Two files:
- `geyser_custom_mappings/tricore_crowns.json`  → put in `plugins/Geyser-Spigot/custom_mappings/`
- `TriCore-Crowns-Bedrock.mcpack`               → put in `plugins/Geyser-Spigot/packs/`

In `plugins/Geyser-Spigot/config.yml` set:
```yaml
add-non-bedrock-items: true
```
Then restart the server (Geyser rebuilds its item registry on start). Bedrock players will see the correct
crown **icon**, can equip it as a helmet, and get the armor (armor is applied server-side, so it's always
correct on Bedrock).

### Bedrock caveat (worn 3D model)
The Java pack renders the exact 3D crown on the head. On Bedrock the *icon* + *equip* + *armor* are solid,
but the **worn** appearance uses a best-effort attachable (`attachables/crown_*.json`) mapped onto the
vanilla helmet geometry — I couldn't runtime-test it here. If the worn crown looks off on a Bedrock client,
send me a screenshot and I'll build a bespoke Bedrock crown geometry to match the Java look exactly.

---

## Files in this bundle
```
dist/
  TriCore-Crowns-ResourcePack.zip      Java resource pack (host it / merge it)
  TriCore-Crowns-Bedrock.mcpack        Bedrock pack for Geyser
  geyser_custom_mappings/
    tricore_crowns.json                Geyser item mapping
  CROWNS-INSTALL.md                    this file
resourcepack/
  TriCore-Crowns/                      unzipped Java pack (to merge into an existing pack)
  TriCore-Crowns-Bedrock/             unzipped Bedrock pack
```
