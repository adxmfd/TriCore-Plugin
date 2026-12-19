package com.tricore.dungeon.mob;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pure-logic regression for {@link PartyScaling} ({@code dungeon-combat} spec Part 5/6): the shipped HP table + count
 * bonus, size clamping, and config-override guards.
 */
class PartyScalingTest {

    @Test
    void defaultHpTableMatchesSpec() {
        PartyScaling p = PartyScaling.defaults();
        assertEquals(1.00, p.hpMultiplier(1), 1e-9);
        assertEquals(1.35, p.hpMultiplier(2), 1e-9);
        assertEquals(1.70, p.hpMultiplier(3), 1e-9);
        assertEquals(2.05, p.hpMultiplier(4), 1e-9);
        assertEquals(2.40, p.hpMultiplier(5), 1e-9);
    }

    @Test
    void countBonusMatchesSpecRanges() {
        PartyScaling p = PartyScaling.defaults();
        assertEquals(0, p.countBonus(1));
        assertEquals(1, p.countBonus(2)); // spec 2p: +0..1
        assertEquals(2, p.countBonus(3)); // spec 3p: +1..2
        assertEquals(2, p.countBonus(4)); // spec 4p: +2
        assertEquals(3, p.countBonus(5)); // spec 5p: +2..3
    }

    @Test
    void sizeClampsBelowOneAndAboveMax() {
        PartyScaling p = PartyScaling.defaults();
        assertEquals(p.hpMultiplier(1), p.hpMultiplier(0), 1e-9);
        assertEquals(p.hpMultiplier(1), p.hpMultiplier(-3), 1e-9);
        assertEquals(p.hpMultiplier(5), p.hpMultiplier(6), 1e-9);
        assertEquals(p.hpMultiplier(5), p.hpMultiplier(99), 1e-9);
        assertEquals(p.countBonus(5), p.countBonus(50));
    }

    @Test
    void customTablesAreHonoured() {
        PartyScaling p = new PartyScaling(
                new double[]{9, 1.0, 2.0, 3.0, 4.0, 5.0},
                new int[]{9, 0, 5, 0, 0, 0});
        assertEquals(2.0, p.hpMultiplier(2), 1e-9);
        assertEquals(5, p.countBonus(2));
    }

    @Test
    void zeroOrNegativeEntriesFallBackToSafeDefaults() {
        // A broken config (all zeros) must never zero out a mob's HP — the guard clamps hp entries to 1.0.
        PartyScaling bad = new PartyScaling(new double[]{0, 0, 0, 0, 0, 0}, new int[]{0, 0, 0, 0, 0, 0});
        assertEquals(1.0, bad.hpMultiplier(3), 1e-9);
        assertEquals(0, bad.countBonus(3));
    }
}
