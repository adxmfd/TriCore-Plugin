package com.tricore.dungeon.mob;

import java.util.Locale;

/**
 * The three authored dungeon-mob roles ({@code dungeon-combat} spec Part 1/2/10): a common {@link #NORMAL} enemy, a
 * rare authored {@link #ELITE} (a stronger version of a normal mob with one enhanced mechanic — never a random affix
 * pile), and a rare {@link #MINIBOSS} room encounter with a small real moveset. The class drives presentation
 * (name/glow), the PDC identity tag, and reward eligibility — it is <b>not</b> a stat multiplier (stats live on the
 * {@link DungeonMobType}). Pure data — no Bukkit.
 */
public enum MobClass {
    NORMAL,
    ELITE,
    MINIBOSS;

    /** The lowercase id used in PDC / debug output (e.g. {@code "elite"}). */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** True for the two promoted tiers that get a visible name + glow + the boss-add-style presentation. */
    public boolean isPromoted() {
        return this != NORMAL;
    }

    /** Parse a lowercase/any-case id; NORMAL if unknown. */
    public static MobClass fromId(String id) {
        if (id == null) return NORMAL;
        try {
            return valueOf(id.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return NORMAL;
        }
    }
}
