package com.civworld;

import com.civworld.CivWorldConfig.Island;

/**
 * The macro-geography engine: converts a world (x, z) into a signed coastline distance, a land factor, and a
 * final surface height, using the island masks + deterministic {@link NoiseBank}. Deep inside an island the
 * height is full vanilla-style terrain; approaching the coast it smoothly descends through the waterline to
 * the sea floor; outside it is ocean. Bound to one resolved seed + config snapshot, and fully stateless per
 * query (safe for parallel chunk generation).
 */
public final class TerrainSampler {

    private final CivWorldConfig cfg;
    private final NoiseBank noise;

    public TerrainSampler(CivWorldConfig cfg, NoiseBank noise) {
        this.cfg = cfg;
        this.noise = noise;
    }

    public CivWorldConfig config() {
        return cfg;
    }

    /**
     * Signed distance (blocks) to the nearest island's distorted coastline: positive inside land, negative
     * out at sea. Coastline noise is asymmetric — bays carve inward freely (to the per-island cap) while
     * peninsulas push outward only to the safety-clamped cap, so islands can never bridge.
     */
    public double signedCoastDistance(double x, double z) {
        double best = -Double.MAX_VALUE;
        double shift = coastShift(x, z);
        for (Island isl : cfg.islands) {
            double ndx = (x - isl.centerX) / isl.radiusX;
            double ndz = (z - isl.centerZ) / isl.radiusZ;
            double r = Math.sqrt(ndx * ndx + ndz * ndz);
            double avgR = 0.5 * (isl.radiusX + isl.radiusZ);
            double baseDist = (1.0 - r) * avgR; // + inside the nominal ellipse, - outside

            double clamped;
            if (shift >= 0) {
                clamped = Math.min(shift, isl.maxOutward);
            } else {
                clamped = -Math.min(-shift, isl.maxInward);
            }
            best = Math.max(best, baseDist + clamped);
        }
        return best;
    }

    /** Raw coastline displacement in blocks (broad + detail octaves), pre-clamp; in roughly ±(large+detail). */
    private double coastShift(double x, double z) {
        double large = noise.coastLarge(x, z, cfg.largeNoiseScale) * cfg.largeNoiseStrength;
        double detail = noise.coastDetail(x, z, cfg.detailNoiseScale) * cfg.detailNoiseStrength;
        return large + detail;
    }

    /** 0 = open ocean, 1 = full-strength land; smooth over the transition width just inside the coast. */
    public double landFactor(double x, double z) {
        return smoothstep(0.0, cfg.transitionWidth, signedCoastDistance(x, z));
    }

    /** Final solid-terrain top Y for a column (before vanilla surface/caves are applied). */
    public double surfaceHeight(double x, double z) {
        double signed = signedCoastDistance(x, z);
        double land = landFactor(signed);

        double hills = noise.hills(x, z, cfg.terrainScale);              // -1..1
        double mtnRaw = noise.mountain(x, z, cfg.mountainScale);         // -1..1
        double mountainMask = smoothstep(0.25, 0.75, mtnRaw);           // only the higher band is mountainous

        double landHeight = cfg.waterLevel
                + cfg.baseAmplitude * (0.4 + 0.6 * hills)
                + cfg.mountainAmplitude * mountainMask * (0.5 + 0.5 * hills);
        landHeight = Math.max(landHeight, cfg.waterLevel + 2); // interiors always sit above the waterline

        double oceanFloor = oceanFloor(signed);
        return lerp(oceanFloor, landHeight, land);
    }

    /** Sea-floor height: shallow near the coast, dropping to deep-ocean depth with distance offshore. */
    private double oceanFloor(double signed) {
        double offshore = Math.max(0.0, -signed);
        double t = clamp01(offshore / cfg.deepOceanDistance);
        return lerp(cfg.floorY, cfg.deepOceanY, t);
    }

    private double landFactor(double signed) {
        return smoothstep(0.0, cfg.transitionWidth, signed);
    }

    // ---- climate passthrough (used by the biome provider) ----

    public double temperature(double x, double z) {
        return noise.temperature(x, z);
    }

    public double humidity(double x, double z) {
        return noise.humidity(x, z);
    }

    // ---- math helpers ----

    public static double smoothstep(double edge0, double edge1, double v) {
        if (edge1 <= edge0) return v >= edge1 ? 1.0 : 0.0;
        double t = clamp01((v - edge0) / (edge1 - edge0));
        return t * t * (3.0 - 2.0 * t);
    }

    public static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    public static double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }
}
