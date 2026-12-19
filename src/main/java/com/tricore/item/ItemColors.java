package com.tricore.item;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

/**
 * Thematic item-name / footer colours (REDESIGN-AUTHORITY §3) — the replacement for the removed rarity palette.
 * Colour conveys the item's <b>family/source</b> (material, key, template, tome, enchant-upgrade, boss-unique),
 * never a rarity. Tome'd/tiered vanilla gear keeps its plain name (white). A def may still override via an
 * explicit hex; otherwise the colour is derived from the id prefix here — the single place item colour is decided,
 * so the name (factory) and the footer (renderer) always agree.
 */
public final class ItemColors {

    private ItemColors() {}

    public static final TextColor MATERIAL = TextColor.color(0xAAAAAA);
    public static final TextColor KEY = TextColor.color(0x2AD4C0);
    public static final TextColor TEMPLATE = TextColor.color(0xFFAA00);
    public static final TextColor TOME = TextColor.color(0xB15FE0);
    public static final TextColor ENCHANT = TextColor.color(0x55C8FF);
    public static final TextColor BOSS_UNIQUE = TextColor.color(0x8FE0FF); // generic; a boss-unique def may override
    public static final TextColor DEFAULT = NamedTextColor.WHITE;

    /** Resolve the display colour for an id, honouring an explicit hex override (e.g. {@code "#7FE3D6"}) if given. */
    public static TextColor forId(String id, String overrideHex) {
        if (overrideHex != null && !overrideHex.isBlank()) {
            TextColor c = TextColor.fromHexString(overrideHex.startsWith("#") ? overrideHex : "#" + overrideHex);
            if (c != null) return c;
        }
        if (id == null) return DEFAULT;
        if (id.startsWith("tome_")) return TOME;
        if (id.startsWith("key_")) return KEY;
        if (id.startsWith("template_")) return TEMPLATE;
        if (id.startsWith("mat_")) return MATERIAL;
        if (id.startsWith("util_")) return MATERIAL;
        if (id.startsWith("ench_") || id.startsWith("enchant_")) return ENCHANT;
        if (id.startsWith("bossunique_")) return BOSS_UNIQUE;
        return DEFAULT;
    }
}
