package com.tricore.watchdog;

/**
 * Pure geometry helpers for the combat checks — kept free of Bukkit types so the reach and look-angle
 * maths are unit-testable.
 */
public final class WatchdogMath {

    private WatchdogMath() {}

    /**
     * Shortest distance from a point to an axis-aligned bounding box (0 if the point is inside). Used by
     * the reach check to measure how far a player was from the <em>nearest surface</em> of their target's
     * hitbox — far more forgiving (and false-positive-resistant) than a centre-to-centre distance.
     */
    public static double distancePointToBox(double px, double py, double pz,
                                            double minX, double minY, double minZ,
                                            double maxX, double maxY, double maxZ) {
        double dx = axisGap(px, minX, maxX);
        double dy = axisGap(py, minY, maxY);
        double dz = axisGap(pz, minZ, maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double axisGap(double p, double min, double max) {
        if (p < min) return min - p;
        if (p > max) return p - max;
        return 0.0;
    }

    /**
     * Angle (degrees, 0–180) between the direction a player is facing and the direction from their eye to
     * a target. A legitimate melee hit lands on something the attacker is looking near (small angle); a
     * kill-aura that snaps onto targets to the side or behind produces a large angle. Returns 0 when
     * either vector is degenerate (zero length) so a coincident target can never be flagged.
     */
    public static double lookAngleDegrees(double lookX, double lookY, double lookZ,
                                          double toX, double toY, double toZ) {
        double lookLen = Math.sqrt(lookX * lookX + lookY * lookY + lookZ * lookZ);
        double toLen = Math.sqrt(toX * toX + toY * toY + toZ * toZ);
        if (lookLen == 0.0 || toLen == 0.0) return 0.0;
        double dot = (lookX * toX + lookY * toY + lookZ * toZ) / (lookLen * toLen);
        // Clamp against floating-point drift so acos never sees a value just outside [-1, 1].
        if (dot > 1.0) dot = 1.0;
        else if (dot < -1.0) dot = -1.0;
        return Math.toDegrees(Math.acos(dot));
    }
}
