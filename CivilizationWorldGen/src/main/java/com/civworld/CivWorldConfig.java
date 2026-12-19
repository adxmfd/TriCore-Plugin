package com.civworld;

import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * Immutable snapshot of {@code config.yml}. Rebuilt on load/reload; the generator swaps to a new snapshot
 * atomically. All lengths are in blocks; noise "scale" values are frequencies (smaller = broader features).
 */
public final class CivWorldConfig {

    /** One island's ellipse plus its resolved (safety-clamped) coastline caps. */
    public static final class Island {
        public final double centerX, centerZ, radiusX, radiusZ;
        public double maxOutward; // resolved after cross-island safety clamp
        public double maxInward;

        Island(double cx, double cz, double rx, double rz) {
            this.centerX = cx;
            this.centerZ = cz;
            this.radiusX = Math.max(1, rx);
            this.radiusZ = Math.max(1, rz);
        }

        double minRadius() {
            return Math.min(radiusX, radiusZ);
        }
    }

    public final String worldName;
    public final boolean autoCreate;
    public final boolean debug;
    public final World.Environment environment;
    public final int waterLevel;
    public final long seedOverride;
    public final double borderSize;

    public final Island west, east, neutral;
    public final Island[] islands;

    public final double transitionWidth;
    public final double largeNoiseScale, largeNoiseStrength;
    public final double detailNoiseScale, detailNoiseStrength;
    public final double maxOutward, maxInward, minChannel;

    public final double baseAmplitude, mountainAmplitude, terrainScale, mountainScale;

    public final int floorY, deepOceanY;
    public final double deepOceanDistance;

    private CivWorldConfig(FileConfiguration c) {
        worldName = c.getString("world.name", "civilization");
        autoCreate = c.getBoolean("world.auto-create", true);
        debug = c.getBoolean("world.debug", false);
        environment = parseEnvironment(c.getString("world.environment", "NORMAL"));
        waterLevel = c.getInt("world.water-level", 62);
        seedOverride = c.getLong("world.seed-override", 0L);
        borderSize = c.getDouble("world.border-size", 12000.0);

        west = island(c, "west-island", -2600, 0, 2100, 2300);
        east = island(c, "east-island", 2600, 0, 2100, 2300);
        neutral = island(c, "neutral-island", 0, 0, 350, 350);
        islands = new Island[]{west, east, neutral};

        transitionWidth = Math.max(1, c.getDouble("coast.transition-width", 250));
        largeNoiseScale = c.getDouble("coast.large-noise-scale", 0.00060);
        largeNoiseStrength = c.getDouble("coast.large-noise-strength", 170.0);
        detailNoiseScale = c.getDouble("coast.detail-noise-scale", 0.00300);
        detailNoiseStrength = c.getDouble("coast.detail-noise-strength", 45.0);
        maxOutward = Math.max(0, c.getDouble("coast.max-outward", 60.0));
        maxInward = Math.max(0, c.getDouble("coast.max-inward", 260.0));
        minChannel = Math.max(0, c.getDouble("coast.min-channel", 48.0));

        baseAmplitude = c.getDouble("terrain.base-amplitude", 22.0);
        mountainAmplitude = c.getDouble("terrain.mountain-amplitude", 55.0);
        terrainScale = c.getDouble("terrain.terrain-scale", 0.00550);
        mountainScale = c.getDouble("terrain.mountain-scale", 0.00160);

        floorY = c.getInt("ocean.floor-y", 50);
        deepOceanY = c.getInt("ocean.deep-ocean-y", 30);
        deepOceanDistance = Math.max(1, c.getDouble("ocean.deep-ocean-distance", 1200));

        resolveCoastCaps();
    }

    public static CivWorldConfig load(FileConfiguration c) {
        return new CivWorldConfig(c);
    }

    private Island island(FileConfiguration c, String path, double cx, double cz, double rx, double rz) {
        return new Island(
                c.getDouble(path + ".center-x", cx),
                c.getDouble(path + ".center-z", cz),
                c.getDouble(path + ".radius-x", rx),
                c.getDouble(path + ".radius-z", rz));
    }

    /**
     * Per-island coastline caps. Outward push is limited so no two islands can bridge (keeps a
     * {@code min-channel} of open water); inward carve is limited to a fraction of the island radius so
     * small islands stay continuous. Returns whether any cap had to be reduced for safety.
     */
    private void resolveCoastCaps() {
        for (Island a : islands) {
            double outwardSafety = Double.MAX_VALUE;
            for (Island b : islands) {
                if (b == a) continue;
                double gap = nominalGap(a, b);
                // Each island may push out at most (gap - channel)/2 toward the other before they meet.
                double allowed = (gap - minChannel) / 2.0;
                outwardSafety = Math.min(outwardSafety, allowed);
            }
            a.maxOutward = clampNonNeg(Math.min(Math.min(maxOutward, 0.15 * a.minRadius()), outwardSafety));
            a.maxInward = Math.min(maxInward, 0.35 * a.minRadius());
        }
    }

    /** Approximate edge-to-edge gap (blocks) between two island ellipses along the centre-to-centre line. */
    private static double nominalGap(Island a, Island b) {
        double dx = b.centerX - a.centerX;
        double dz = b.centerZ - a.centerZ;
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist < 1e-6) return -Math.max(a.minRadius(), b.minRadius());
        // Radius of each ellipse in the direction of the other (unit-vector scaled).
        double ux = dx / dist, uz = dz / dist;
        double ra = radiusInDirection(a, ux, uz);
        double rb = radiusInDirection(b, -ux, -uz);
        return dist - ra - rb;
    }

    private static double radiusInDirection(Island i, double ux, double uz) {
        // Ellipse radius along a unit direction: 1 / sqrt((ux/rx)^2 + (uz/rz)^2).
        double a = ux / i.radiusX, b = uz / i.radiusZ;
        double denom = Math.sqrt(a * a + b * b);
        return denom < 1e-9 ? Math.max(i.radiusX, i.radiusZ) : 1.0 / denom;
    }

    /** True if the configured radii/gaps forced an outward-cap reduction (worth warning about). */
    public boolean outwardWasClamped() {
        for (Island a : islands) {
            if (a.maxOutward < Math.min(maxOutward, 0.15 * a.minRadius()) - 1e-6) return true;
        }
        return false;
    }

    private static double clampNonNeg(double v) {
        return v < 0 ? 0 : v;
    }

    private static World.Environment parseEnvironment(String s) {
        try {
            return World.Environment.valueOf(s.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (Exception e) {
            return World.Environment.NORMAL;
        }
    }
}
