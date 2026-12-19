package com.tricore.dungeon.rng;

/**
 * The RNG-meter mechanic ({@code canon/rng-meter.md} §3): a mildly convex escalating drop chance plus a hard
 * guarantee at 100%. {@code chance(x) = b + (C − b) · x^exponent}, so the chance stays low early and climbs toward
 * the ceiling {@code C} late — the <i>guarantee</i>, not the roll, is the real safety net. Pure math, unit-tested.
 */
public final class RngMeterMath {

    private RngMeterMath() {}

    /** Escalating drop chance for a selected target at meter progress {@code x} (0..1). */
    public static double chance(double x, double base, double ceiling, double exponent) {
        double cx = Math.max(0.0, Math.min(1.0, x));
        double e = exponent <= 0 ? 2.0 : exponent;
        return base + (ceiling - base) * Math.pow(cx, e);
    }

    /** True when the meter has reached the hard guarantee. */
    public static boolean guaranteed(double x) {
        return x >= 1.0;
    }

    /** Add {@code delta} progress, clamped to [0,1]. */
    public static double advance(double x, double delta) {
        return Math.max(0.0, Math.min(1.0, x + delta));
    }
}
