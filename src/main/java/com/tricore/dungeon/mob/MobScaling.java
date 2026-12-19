package com.tricore.dungeon.mob;

import com.tricore.dungeon.def.DifficultyDef;

/**
 * The one place trash/elite/miniboss stats are scaled ({@code dungeon-combat} spec Part 4/5). HP scales by BOTH the
 * difficulty HP multiplier and the party-size HP multiplier ({@code hp = base × difficulty.hpMult × party.hp(size)});
 * outgoing damage scales by the difficulty damage multiplier ONLY (party size must not make hits deadlier). Pure —
 * no Bukkit — so every difficulty/party combination is unit-testable, and {@link DungeonMobFactory} + the
 * {@code /tricore dungeon mobinfo} command both read the exact same math.
 */
public final class MobScaling {

    /**
     * Ceiling on a mob's scaled melee attack-damage attribute (spine §3.8 "no untelegraphed one-shot"). Difficulty
     * pushes the top-tier miniboss/elite melee above this (13×1.70 = 22.1, 12×1.70 = 20.4); auto-attacks have no
     * counterplay window, so they are clamped here to the same ceiling the telegraphed boss/ability hits use.
     */
    public static final double MELEE_DAMAGE_CAP = 18.0;

    private MobScaling() {}

    /** Scaled max health: {@code baseHp × difficulty.hpMult × party.hpMultiplier(partySize)}. */
    public static double scaledHp(double baseHp, DifficultyDef diff, PartyScaling party, int partySize) {
        double d = diff != null ? diff.hpMult() : 1.0;
        double p = party != null ? party.hpMultiplier(partySize) : 1.0;
        return baseHp * d * p;
    }

    /**
     * Scaled attack damage: {@code baseDamage × difficulty.damageMult} (party size intentionally excluded), clamped
     * to {@link #MELEE_DAMAGE_CAP} so a single auto-attack can never one-shot a full-HP player.
     */
    public static double scaledDamage(double baseDamage, DifficultyDef diff) {
        double d = diff != null ? diff.damageMult() : 1.0;
        return Math.min(MELEE_DAMAGE_CAP, baseDamage * d);
    }

    /** Resolve a catalog {@link DungeonMobType} into a fully-scaled {@link MobSpec} for the given run + party size. */
    public static MobSpec resolve(DungeonMobType type, DifficultyDef diff, PartyScaling party, int partySize) {
        return new MobSpec(
                type,
                scaledHp(type.baseHp(), diff, party, partySize),
                scaledDamage(type.baseDamage(), diff),
                type.armor(),
                type.armorToughness(),
                type.speedMult(),
                type.knockbackResist(),
                type.sizeScale(),
                type.armorKit(),
                type.ability(),
                type.mobClass());
    }
}
