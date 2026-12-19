package com.tricore.dungeon.rng;

/**
 * The six RNG-meter balance categories ({@code canon/rng-meter.md} §5 / admin-config). Each carries a base chance
 * {@code b}, a pre-guarantee ceiling {@code C}, and the meter progress added per COMPLETED run by difficulty
 * (normal→mythic). Mandatory progression fills fast; prestige (boss-unique / enchant-upgrade / cosmetic) is long.
 * Values are INITIAL PLAYTEST defaults (config-overridable under {@code dungeon.rng-meter.categories.*}).
 */
public enum RngCategory {

    PROGRESSION(0.08, 0.25, new int[]{15, 20, 25, 33, 50}),
    BOSS_MATERIAL(0.05, 0.18, new int[]{8, 11, 14, 18, 25}),
    UPGRADE_TOME(0.06, 0.20, new int[]{10, 13, 17, 22, 30}),
    ENCHANT_UPGRADE(0.04, 0.14, new int[]{7, 9, 12, 15, 20}),
    BOSS_UNIQUE(0.03, 0.12, new int[]{5, 7, 9, 12, 16}),
    COSMETIC(0.02, 0.08, new int[]{3, 4, 5, 7, 10});

    private final double baseChance;
    private final double ceilingChance;
    private final int[] progressPercentByDifficulty; // indexed by DifficultyDef.order() 0..4

    RngCategory(double baseChance, double ceilingChance, int[] progressPercentByDifficulty) {
        this.baseChance = baseChance;
        this.ceilingChance = ceilingChance;
        this.progressPercentByDifficulty = progressPercentByDifficulty;
    }

    public double baseChance() {
        return baseChance;
    }

    public double ceilingChance() {
        return ceilingChance;
    }

    /** Meter progress (0..1) added to the selected target per COMPLETED run at difficulty {@code order} (0..4). */
    public double progressPerRun(int difficultyOrder) {
        int i = Math.max(0, Math.min(progressPercentByDifficulty.length - 1, difficultyOrder));
        return progressPercentByDifficulty[i] / 100.0;
    }

    public String id() {
        return name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }
}
