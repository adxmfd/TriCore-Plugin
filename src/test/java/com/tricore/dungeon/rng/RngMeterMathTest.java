package com.tricore.dungeon.rng;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the RNG-meter mechanic ({@code canon/rng-meter.md} §3 acceptance: convex ramp + 100%
 * guarantee). Locks the worked example (Gravekeeper's Heart b=5%, C=18% at x=0.64 ≈ 10%), the endpoints, the
 * convex shape, the guarantee threshold, and clamped advancement.
 */
class RngMeterMathTest {

    @Test
    void endpointsAreBaseAndCeiling() {
        assertEquals(0.05, RngMeterMath.chance(0.0, 0.05, 0.18, 2.0), 1e-9);
        assertEquals(0.18, RngMeterMath.chance(1.0, 0.05, 0.18, 2.0), 1e-9);
    }

    @Test
    void matchesTheCanonWorkedExample() {
        // Crypt · Gravekeeper's Heart (BOSS MATERIAL b=5% C=18%) at x=0.64 → 5% + 13%·0.64² ≈ 10.3%.
        double c = RngMeterMath.chance(0.64, 0.05, 0.18, 2.0);
        assertEquals(0.10325, c, 0.0005);
    }

    @Test
    void rampIsConvexAndMonotonic() {
        double prev = -1;
        for (double x = 0; x <= 1.0001; x += 0.1) {
            double c = RngMeterMath.chance(x, 0.08, 0.25, 2.0);
            assertTrue(c >= prev, "chance must be non-decreasing in x");
            prev = c;
        }
        // convex: midpoint chance is below the linear midpoint (closer to base than to ceiling)
        double mid = RngMeterMath.chance(0.5, 0.08, 0.25, 2.0);
        double linearMid = (0.08 + 0.25) / 2.0;
        assertTrue(mid < linearMid, "squared ramp keeps the mid-meter chance below linear");
    }

    @Test
    void guaranteeThreshold() {
        assertFalse(RngMeterMath.guaranteed(0.99));
        assertTrue(RngMeterMath.guaranteed(1.0));
        assertTrue(RngMeterMath.guaranteed(1.5));
    }

    @Test
    void advanceClamps() {
        assertEquals(0.5, RngMeterMath.advance(0.3, 0.2), 1e-9);
        assertEquals(1.0, RngMeterMath.advance(0.9, 0.5), 1e-9); // capped at 1
        assertEquals(0.0, RngMeterMath.advance(0.1, -0.5), 1e-9); // floored at 0
    }

    @Test
    void progressPerRunRisesWithDifficulty() {
        assertEquals(0.15, RngCategory.PROGRESSION.progressPerRun(0), 1e-9); // normal
        assertEquals(0.50, RngCategory.PROGRESSION.progressPerRun(4), 1e-9); // mythic
        assertTrue(RngCategory.BOSS_UNIQUE.progressPerRun(4) > RngCategory.BOSS_UNIQUE.progressPerRun(0));
    }
}
