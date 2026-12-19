package com.tricore.rpg.vfx;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-geometry tests for the centralized VFX primitives (REDESIGN §R2.6 §10). The particle emission itself is an
 * in-game check, but the point layouts that shape every effect (ring / arc footprints) are deterministic math and
 * are verified here so the effects can't silently degenerate.
 */
class AbilityVfxGeometryTest {

    @Test
    void ringOffsetsLieOnTheCircleWithTheRightCount() {
        List<Vector> pts = AbilityVfxService.ringOffsets(5.0, 12);
        assertEquals(12, pts.size());
        for (Vector v : pts) {
            assertEquals(0.0, v.getY(), 1.0e-9, "ring is horizontal");
            assertEquals(5.0, Math.hypot(v.getX(), v.getZ()), 1.0e-6, "point on radius-5 circle");
        }
    }

    @Test
    void ringOffsetsHandlesDegenerateInput() {
        assertTrue(AbilityVfxService.ringOffsets(5.0, 0).isEmpty());
        assertTrue(AbilityVfxService.ringOffsets(-1.0, 8).isEmpty());
    }

    @Test
    void arcOffsetsStayWithinTheArcCentredOnTheDirection() {
        Vector dir = new Vector(1, 0, 0); // +x
        double arc = 90.0;
        List<Vector> pts = AbilityVfxService.arcOffsets(dir, 4.0, arc, 7);
        assertEquals(7, pts.size());
        for (Vector v : pts) {
            assertEquals(0.0, v.getY(), 1.0e-9);
            assertEquals(4.0, Math.hypot(v.getX(), v.getZ()), 1.0e-6, "point on radius-4 arc");
            double deg = Math.toDegrees(Math.atan2(v.getZ(), v.getX()));
            assertTrue(deg >= -46.0 && deg <= 46.0, "within ±45° of +x, was " + deg);
        }
    }

    @Test
    void arcOffsetsSinglePointFollowsTheDirection() {
        List<Vector> pts = AbilityVfxService.arcOffsets(new Vector(0, 0, 1), 3.0, 120, 1);
        assertEquals(1, pts.size());
        Vector v = pts.get(0);
        assertEquals(3.0, v.getZ(), 1.0e-6, "single arc point aims down +z");
        assertEquals(0.0, v.getX(), 1.0e-6);
    }

    @Test
    void arcOffsetsHandlesDegenerateInput() {
        assertTrue(AbilityVfxService.arcOffsets(new Vector(1, 0, 0), 4.0, 90, 0).isEmpty());
        assertTrue(AbilityVfxService.arcOffsets(null, 4.0, 90, 5).isEmpty());
    }
}
