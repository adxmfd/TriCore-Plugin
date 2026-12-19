package com.tricore.watchdog;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WatchdogMathTest {

    @Test
    void pointInsideBoxIsZeroDistance() {
        assertEquals(0.0, WatchdogMath.distancePointToBox(0.5, 0.5, 0.5,
                0, 0, 0, 1, 1, 1), 1e-9);
    }

    @Test
    void distanceIsToNearestSurface() {
        // 1 block to the +X face.
        assertEquals(1.0, WatchdogMath.distancePointToBox(2, 0.5, 0.5,
                0, 0, 0, 1, 1, 1), 1e-9);
        // Diagonally off a corner.
        assertEquals(Math.sqrt(3), WatchdogMath.distancePointToBox(2, 2, 2,
                0, 0, 0, 1, 1, 1), 1e-9);
    }

    @Test
    void lookAngleMatchesKnownDirections() {
        // Looking straight at the target.
        assertEquals(0.0, WatchdogMath.lookAngleDegrees(1, 0, 0, 1, 0, 0), 1e-6);
        // Target 90° to the side.
        assertEquals(90.0, WatchdogMath.lookAngleDegrees(1, 0, 0, 0, 0, 1), 1e-6);
        // Target directly behind.
        assertEquals(180.0, WatchdogMath.lookAngleDegrees(1, 0, 0, -1, 0, 0), 1e-6);
    }

    @Test
    void degenerateVectorsNeverThrowAndReportZero() {
        assertEquals(0.0, WatchdogMath.lookAngleDegrees(0, 0, 0, 1, 0, 0), 1e-9);
        assertEquals(0.0, WatchdogMath.lookAngleDegrees(1, 0, 0, 0, 0, 0), 1e-9);
    }
}
