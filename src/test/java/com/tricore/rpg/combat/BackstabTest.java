package com.tricore.rpg.combat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic tests for the Dagger {@link BackstabListener#isBehind} rear-arc geometry — the deterministic positional
 * rule (not a random Crit) that makes Backstab belong to the Dagger. The on-hit ×1.5 application to a real
 * {@link org.bukkit.event.entity.EntityDamageByEntityEvent} (and the synthetic-damage exclusion) is server-side and
 * verified in-game; this locks the "am I behind the victim?" maths. Minecraft yaw: facing = (−sin yaw, cos yaw), so
 * yaw 0 faces +Z.
 */
class BackstabTest {

    private static final double REAR = -0.35; // the default rear-arc threshold

    @Test
    void directlyBehindIsABackstab() {
        // Victim at origin facing +Z (yaw 0); attacker at −Z (directly behind).
        assertTrue(BackstabListener.isBehind(0, 0, 0, 0, -2, REAR));
    }

    @Test
    void straightAheadIsNeverABackstab() {
        assertFalse(BackstabListener.isBehind(0, 0, 0, 0, 2, REAR), "attacker in front");
    }

    @Test
    void theSideIsNotWithinTheRearArc() {
        assertFalse(BackstabListener.isBehind(0, 0, 0, 3, 0, REAR), "attacker directly to the side (dot ≈ 0)");
    }

    @Test
    void yawRotatesTheRearArc() {
        // yaw −90 → facing (+X); behind is −X.
        assertTrue(BackstabListener.isBehind(-90, 0, 0, -2, 0, REAR), "behind a +X-facing victim");
        assertFalse(BackstabListener.isBehind(-90, 0, 0, 2, 0, REAR), "in front of a +X-facing victim");
    }

    @Test
    void occupyingTheSameSpotIsNotABackstab() {
        assertFalse(BackstabListener.isBehind(0, 0, 0, 0, 0, REAR));
    }

    @Test
    void aWiderThresholdAcceptsMoreOfTheRear() {
        // A shallow behind-and-to-the-side position: rejected by a strict −0.9, accepted by a lenient −0.1.
        assertFalse(BackstabListener.isBehind(0, 0, 0, 2, -1, -0.9), "strict arc rejects a rear-quarter attacker");
        assertTrue(BackstabListener.isBehind(0, 0, 0, 2, -1, -0.1), "lenient arc accepts it");
    }
}
