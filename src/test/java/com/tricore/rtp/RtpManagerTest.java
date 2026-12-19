package com.tricore.rtp;

import org.junit.jupiter.api.Test;

import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** In-package so it can reach the package-private {@link RtpManager#pickColumn}. */
class RtpManagerTest {

    @Test
    void pickedColumnsStayWithinTheRing() {
        RandomGenerator rnd = new java.util.Random(1234);
        int centerX = 100, centerZ = -50, min = 200, max = 5000;
        for (int i = 0; i < 5000; i++) {
            int[] c = RtpManager.pickColumn(centerX, centerZ, min, max, rnd);
            double dx = c[0] - centerX, dz = c[1] - centerZ;
            double dist = Math.sqrt(dx * dx + dz * dz);
            // allow a couple of blocks of rounding slack at the edges
            assertTrue(dist >= min - 2 && dist <= max + 2,
                    "distance " + dist + " outside [" + min + "," + max + "]");
        }
    }

    @Test
    void areaUniformSamplingDoesNotClusterAtCentre() {
        // With area-uniform radius, roughly half the points should fall beyond the mid RADIUS
        // (not the mid area). For a full disc that fraction is ~1 - 0.5^2 = 0.75; assert a loose bound
        // that a uniform-in-radius (buggy) sampler — which gives ~0.5 — would fail.
        RandomGenerator rnd = new java.util.Random(99);
        int min = 0, max = 1000, mid = 500, beyond = 0, n = 20000;
        for (int i = 0; i < n; i++) {
            int[] c = RtpManager.pickColumn(0, 0, min, max, rnd);
            if (Math.sqrt((double) c[0] * c[0] + (double) c[1] * c[1]) > mid) beyond++;
        }
        double frac = beyond / (double) n;
        assertTrue(frac > 0.65, "expected area-uniform spread (~0.75 beyond mid radius), got " + frac);
    }
}
