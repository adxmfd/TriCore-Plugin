# TriCore resource pack (DEV) — crowns + Tome icons

The forced Java pack **`TriCore-Crowns-ResourcePack.zip`** now contains the crowns and the **Tome book icons** only.
**Weapon Styles are visually vanilla** (the experimental custom weapon models were removed 2026-09-19); a styled
weapon renders as its real Minecraft item, and the plugin never sets a weapon-style model. Spectacle lives in the
**Tome ability VFX**, not the item art.

- **File:** `dist/TriCore-Crowns-ResourcePack.zip`
- **Size:** 12,259 bytes
- **SHA1:** `ac385eb7505fb6380806aa0a11cfffb508c05e52`
- **Contents:** crowns (unchanged) + `tricore:tome/{groundbreaker,cleave,sunder,volley}` book icons. No
  `weapon_style/*` assets.

## Re-hosting is OPTIONAL this build

The jar (4.1.2) makes Weapon Styles vanilla-visual on its own, and the Tome book icons already exist in the
previously-hosted pack — so **you do not have to re-host** just to get the vanilla-weapon behaviour. Re-host only to
drop the now-unused `weapon_style/*` files from the served pack. If you do re-host, upload
`dist/TriCore-Crowns-ResourcePack.zip` (→ `download.mc-packs.net/pack/ac385eb7505fb6380806aa0a11cfffb508c05e52.zip`)
and I'll verify it's live + update DEV `server.properties`.

## Tomes are applied at the ANVIL now (survival path)

Put the weapon in the **left** anvil slot and a physical **Tome** in the **right** slot → the same weapon with the
Tome attached previews in the output, for an XP level cost (like an enchanted book). Taking it consumes exactly one
Tome + the XP, never the weapon, and preserves all metadata. Invalid combos (Bow + Groundbreaker, or a weapon that
already has a Tome) show no output. `/tome apply|remove` remain admin/dev shortcuts. The Smithing Table is reserved
for material/tier upgrades (R3).

## Regenerating

- `python tools/gen_weapon_assets.py` — wipes `weapon_style/*` and regenerates the 4 Tome book icons (crowns untouched).
- `python tools/pack_resourcepack.py` — validate (JSON/refs/crowns/dup-ids) + repackage + print size/SHA1.
