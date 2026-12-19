package com.tricore.dungeon.mob;

import java.util.Locale;

/**
 * A dungeon's mob family — the themed roster a dungeon draws from ({@code dungeon-combat} spec Part 1/2, same-day
 * Phase 4/12). All five families now ship a full authored roster (see {@link DungeonMobType}): {@link #CRYPT}
 * (undead + curses), {@link #MINES} (spiders + venom + webs), {@link #BASTION} (forge + magma + armour),
 * {@link #CATACOMBS} (sculk + echo + sonic), {@link #VAULT} (void + astral + gravity). Pure data — no Bukkit.
 */
public enum MobFamily {
    CRYPT,
    MINES,
    BASTION,
    CATACOMBS,
    VAULT;

    /** The lowercase id (e.g. {@code "crypt"}). */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * The family that supplies a dungeon's roster. Each canonical dungeon id (crypt/mines/bastion/catacombs/vault)
     * resolves to its OWN family — there is no production fallback to Crypt now that every roster is authored (spec
     * Phase 12). {@link #CRYPT} is used only as a defensive default for a null/unrecognised id (should never happen
     * for a real dungeon; {@code /tricore dungeon validate} flags any family whose roster is somehow empty). Never
     * returns null.
     */
    public static MobFamily forDungeon(String dungeonId) {
        if (dungeonId == null) return CRYPT;
        try {
            MobFamily fam = valueOf(dungeonId.trim().toUpperCase(Locale.ROOT));
            // Defensive only: a real family always has a roster, so this returns fam. An empty roster (a bug caught by
            // the readiness command) falls back to Crypt so a run never spawns an empty room.
            return DungeonMobType.roster(fam).isEmpty() ? CRYPT : fam;
        } catch (IllegalArgumentException e) {
            return CRYPT;
        }
    }
}
