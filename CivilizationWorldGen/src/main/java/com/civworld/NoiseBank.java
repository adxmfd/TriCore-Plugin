package com.civworld;

import org.bukkit.util.noise.SimplexOctaveGenerator;

/**
 * Deterministic multi-scale noise sourced from Bukkit's {@link SimplexOctaveGenerator}, seeded entirely from
 * the world seed so generation is reproducible. Each field is a distinct octave stack given a fixed
 * per-purpose salt on the seed, so the coastline, terrain, mountains and climate are independent but stable.
 *
 * <p>Thread-safety: the generators are built once in the constructor and only {@code noise()} (a pure read)
 * is called afterwards, so a single instance is safe to share across Paper's parallel chunk workers.
 *
 * <p>IMPORTANT API note: {@link org.bukkit.util.noise.OctaveGenerator#noise(double, double, double, double,
 * boolean)} treats its last two doubles as the inter-octave <b>lacunarity</b> and <b>persistence</b>, and
 * scales the sample coordinate by the generator's {@code xScale}/{@code yScale} (default 1.0). It is NOT a
 * "base frequency" argument. We therefore pre-multiply the coordinates by the desired feature scale and pass
 * lacunarity/persistence explicitly; passing the feature scale as the frequency argument (with unit coord
 * scale) samples noise at raw world coordinates — which gives an uncorrelated value per block, i.e. spikes.
 */
public final class NoiseBank {

    private static final double LACUNARITY = 2.0;
    private static final double PERSISTENCE = 0.5;

    private final SimplexOctaveGenerator coastLarge;
    private final SimplexOctaveGenerator coastDetail;
    private final SimplexOctaveGenerator hills;
    private final SimplexOctaveGenerator mountain;
    private final SimplexOctaveGenerator temperature;
    private final SimplexOctaveGenerator humidity;

    public NoiseBank(long seed) {
        coastLarge = new SimplexOctaveGenerator(seed ^ 0x9E3779B97F4A7C15L, 1);
        coastDetail = new SimplexOctaveGenerator(seed ^ 0xC2B2AE3D27D4EB4FL, 1);
        hills = new SimplexOctaveGenerator(seed ^ 0x165667B19E3779F9L, 4);
        mountain = new SimplexOctaveGenerator(seed ^ 0x27D4EB2F165667C5L, 2);
        temperature = new SimplexOctaveGenerator(seed ^ 0x1F79A7AEC2B2AE3DL, 1);
        humidity = new SimplexOctaveGenerator(seed ^ 0x94D049BB133111EBL, 1);
    }

    /** Broad coastline distortion in [-1, 1]. */
    public double coastLarge(double x, double z, double scale) {
        return coastLarge.noise(x * scale, z * scale, LACUNARITY, PERSISTENCE, true);
    }

    /** Fine coastline distortion in [-1, 1]. */
    public double coastDetail(double x, double z, double scale) {
        return coastDetail.noise(x * scale, z * scale, LACUNARITY, PERSISTENCE, true);
    }

    /** Rolling-hill height field in [-1, 1] (4 octaves of FBM). */
    public double hills(double x, double z, double scale) {
        return hills.noise(x * scale, z * scale, LACUNARITY, PERSISTENCE, true);
    }

    /** Mountain-zone mask field in [-1, 1] (2 octaves). */
    public double mountain(double x, double z, double scale) {
        return mountain.noise(x * scale, z * scale, LACUNARITY, PERSISTENCE, true);
    }

    /** Climate temperature in [-1, 1] (broad). */
    public double temperature(double x, double z) {
        return temperature.noise(x * 0.00035, z * 0.00035, LACUNARITY, PERSISTENCE, true);
    }

    /** Climate humidity in [-1, 1] (broad). */
    public double humidity(double x, double z) {
        return humidity.noise(x * 0.00041, z * 0.00041, LACUNARITY, PERSISTENCE, true);
    }
}
