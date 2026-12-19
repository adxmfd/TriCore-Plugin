package com.tricore.dungeon.mob;

/**
 * How a dungeon mob's armour is realised on the entity ({@code dungeon-combat} spec Part 2 — Graveguard's "visible
 * armor"). {@link #NONE} mobs get their (usually zero) armour from the {@code ARMOR} attribute; armoured mobs instead
 * wear real, non-dropping iron pieces so the plate is <b>visible</b>, and the factory then does NOT also set the
 * {@code ARMOR} attribute for them (equipment already contributes armour — setting both would double it). Extra
 * toughness is always applied via the {@code ARMOR_TOUGHNESS} attribute (iron gear grants no toughness, so there is
 * no double-count). Pure data — no Bukkit.
 */
public enum MobArmorKit {
    /** No worn armour — armour value (if any) comes from the ARMOR attribute. */
    NONE,
    /** Iron helmet + chestplate (visible; ≈8 armour). */
    IRON_PARTIAL,
    /** Full iron set (visible; ≈15 armour). */
    IRON_FULL
}
