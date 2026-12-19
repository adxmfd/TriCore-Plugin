package com.tricore.dungeon.mob;

/**
 * Party-size scaling for dungeon encounters ({@code dungeon-combat} spec Part 5/6): a per-party-size HP multiplier
 * (applied to trash/elite/miniboss HP <b>after</b> the difficulty multiplier) and a per-party-size extra-mob count
 * bonus. Party scaling is deliberately SEPARATE from difficulty scaling and is HP-weighted, not damage-weighted —
 * more players make enemies tankier and encounters a little larger, never one-shot-deadlier (the spec is explicit:
 * "Do NOT scale damage nearly as aggressively with party size"). The boss uses its own per-participant curve
 * ({@link com.tricore.dungeon.def.BossSpec}) and is intentionally NOT scaled through this class.
 *
 * <p>Pure data — no Bukkit. {@link #defaults()} is the shipped canon table; {@code DungeonMobManager} builds an
 * instance from {@code dungeon.party-scaling.*} / {@code dungeon.encounter.count-bonus.*} config and hands it in.
 */
public final class PartyScaling {

    /** Largest party size the tables address; sizes above this clamp to it (matches {@code dungeon.party.max-size}). */
    public static final int MAX_SIZE = 5;

    private final double[] hpMult;   // index 1..MAX_SIZE (index 0 unused)
    private final int[] countBonus;  // index 1..MAX_SIZE (index 0 unused)

    /**
     * @param hpMult     HP multiplier by party size; index 1..{@link #MAX_SIZE} used (must be length ≥ MAX_SIZE+1)
     * @param countBonus extra mobs by party size; index 1..{@link #MAX_SIZE} used (must be length ≥ MAX_SIZE+1)
     */
    public PartyScaling(double[] hpMult, int[] countBonus) {
        this.hpMult = new double[MAX_SIZE + 1];
        this.countBonus = new int[MAX_SIZE + 1];
        for (int i = 1; i <= MAX_SIZE; i++) {
            this.hpMult[i] = (hpMult != null && i < hpMult.length && hpMult[i] > 0) ? hpMult[i] : 1.0;
            this.countBonus[i] = (countBonus != null && i < countBonus.length && countBonus[i] > 0) ? countBonus[i] : 0;
        }
    }

    /** The shipped canon tables (spec Part 5/6): HP 1.00/1.35/1.70/2.05/2.40; count +0/+1/+2/+2/+3. */
    public static PartyScaling defaults() {
        return new PartyScaling(
                new double[]{1.00, 1.00, 1.35, 1.70, 2.05, 2.40},
                new int[]{0, 0, 1, 2, 2, 3});
    }

    /** HP multiplier for {@code partySize} players (clamped to [1, {@link #MAX_SIZE}]). */
    public double hpMultiplier(int partySize) {
        return hpMult[clamp(partySize)];
    }

    /** Extra mobs to add to a base encounter for {@code partySize} players (clamped to [1, {@link #MAX_SIZE}]). */
    public int countBonus(int partySize) {
        return countBonus[clamp(partySize)];
    }

    private static int clamp(int partySize) {
        if (partySize < 1) return 1;
        return Math.min(partySize, MAX_SIZE);
    }
}
