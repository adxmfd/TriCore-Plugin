package com.tricore.dungeon.def;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the R8 <b>6–12 reward-roll</b> quantity lever on the difficulty ladder
 * ({@code dungeons-design.md} Milestone D / R8 Wave 2). Locks the canon per-difficulty weighted-reward-roll counts
 * (Normal 6, Veteran 7-8, Nightmare 8-9, Torment 10-11, Mythic 12) and the {@link DifficultyDef#rolledRewardCount()}
 * draw (always inside {@code [min,max]}, spans the whole inclusive range for ranged tiers, fixed for singletons).
 * Complements {@link DifficultyRegistryTest} (which locks the tier order / hp / lives / attunement) without
 * duplicating it — here only the R8 roll-count + reward-multiplier quantity levers are asserted.
 */
class DifficultyRewardRollsTest {

    private final DifficultyRegistry reg = DifficultyRegistry.defaults();

    @Test
    void rewardRollCountsPerDifficultyMatchTheR8Spec() {
        assertEquals(6, reg.get("normal").rewardRollsMin());
        assertEquals(6, reg.get("normal").rewardRollsMax());

        assertEquals(7, reg.get("veteran").rewardRollsMin());
        assertEquals(8, reg.get("veteran").rewardRollsMax());

        assertEquals(8, reg.get("nightmare").rewardRollsMin());
        assertEquals(9, reg.get("nightmare").rewardRollsMax());

        assertEquals(10, reg.get("torment").rewardRollsMin());
        assertEquals(11, reg.get("torment").rewardRollsMax());

        assertEquals(12, reg.get("mythic").rewardRollsMin());
        assertEquals(12, reg.get("mythic").rewardRollsMax());
    }

    @Test
    void everyTierHasAWellFormedRangeThatClimbsTheLadder() {
        int prevMin = Integer.MIN_VALUE;
        int prevMax = Integer.MIN_VALUE;
        for (DifficultyDef d : reg.ordered()) {
            assertTrue(d.rewardRollsMin() <= d.rewardRollsMax(), d.id() + " min must be ≤ max");
            assertTrue(d.rewardRollsMin() >= 6, d.id() + " floor is the canon 6 rolls (Normal)");
            assertTrue(d.rewardRollsMax() <= 12, d.id() + " ceiling is the canon 12 rolls (Mythic)");
            assertTrue(d.rewardRollsMin() >= prevMin, d.id() + " roll floor never drops down the ladder");
            assertTrue(d.rewardRollsMax() >= prevMax, d.id() + " roll ceiling never drops down the ladder");
            prevMin = d.rewardRollsMin();
            prevMax = d.rewardRollsMax();
        }
    }

    @Test
    void rolledRewardCountStaysInsideTheDeclaredRange() {
        for (DifficultyDef d : reg.ordered()) {
            for (int i = 0; i < 5000; i++) {
                int v = d.rolledRewardCount();
                assertTrue(v >= d.rewardRollsMin() && v <= d.rewardRollsMax(),
                        d.id() + " rolled " + v + " outside [" + d.rewardRollsMin() + "," + d.rewardRollsMax() + "]");
            }
        }
    }

    @Test
    void rangedTiersEventuallyHitBothEndpointsAndSingletonsAreFixed() {
        // Fixed-count tiers (min == max) always return that exact count.
        for (String fixed : List.of("normal", "mythic")) {
            DifficultyDef d = reg.get(fixed);
            for (int i = 0; i < 500; i++) {
                assertEquals(d.rewardRollsMin(), d.rolledRewardCount(), fixed + " is a fixed count");
            }
        }
        // Ranged tiers span the whole inclusive range over enough draws (range size 2 → miss prob ~0 at 100k draws).
        for (String ranged : List.of("veteran", "nightmare", "torment")) {
            DifficultyDef d = reg.get(ranged);
            Set<Integer> seen = new HashSet<>();
            for (int i = 0; i < 100_000 && seen.size() < 2; i++) {
                seen.add(d.rolledRewardCount());
            }
            assertTrue(seen.contains(d.rewardRollsMin()), ranged + " must be able to roll its minimum");
            assertTrue(seen.contains(d.rewardRollsMax()), ranged + " must be able to roll its maximum");
        }
    }

    @Test
    void rewardMultiplierIsAStrictlyClimbingQuantityLever() {
        // The other R8 loot lever: bulk categories scale each pick by rewardMult, so it must climb with difficulty.
        double prev = Double.NEGATIVE_INFINITY;
        for (DifficultyDef d : reg.ordered()) {
            assertTrue(d.rewardMult() > prev, d.id() + " rewardMult must climb the ladder");
            prev = d.rewardMult();
        }
        assertEquals(1.00, reg.get("normal").rewardMult(), 1e-9);
        assertEquals(4.50, reg.get("mythic").rewardMult(), 1e-9);
    }
}
