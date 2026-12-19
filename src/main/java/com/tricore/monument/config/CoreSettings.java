package com.tricore.monument.config;

import org.bukkit.Location;
import org.bukkit.Particle;

import java.util.List;
import java.util.Map;

/**
 * The Core's location and its per-stage visual configuration. The Core reacts as relics are inserted: each
 * stage can light up more blocks, intensify particles, toggle a beacon, and announce a milestone.
 */
public final class CoreSettings {

    /** Visuals for one Core stage (1 = first milestone … 4 = full completion). */
    public record Stage(
            int index,
            List<LightBlock> lights,
            Particle particle,
            int particleAmount,
            double particleRadius,
            boolean beacon,
            String announce,   // MiniMessage broadcast on entering this stage (nullable)
            SoundSpec sound) { // one-time milestone sound (may be NONE)
    }

    /** Optional floating Core display entity that appears at {@code appearStage}. */
    public record DisplaySpec(org.bukkit.Material material, String model, Integer customModelData,
                              float scale, int appearStage) {
    }

    /**
     * The color-changing Core "beacon" beam.
     *
     * @param enabled          whether the beam renders at all
     * @param minStage         only shown once the Monument reaches this stage (1 = when it first wakes)
     * @param height           beam height in blocks
     * @param hueCycleTicks    ticks for one full colour cycle (smaller = faster colour change)
     * @param particlesPerBlock density of the beam per block of height
     * @param radius           swirl radius of the beam (0 = a straight column)
     * @param glassWorld       optional: world of a stained-glass block to recolour (to tint a REAL beacon beam)
     * @param glassX/Y/Z       that block's coordinates
     * @param hasGlass         whether a real-beacon glass block is configured
     * @param glassCycleTicks  how often the glass colour advances
     * @param dormantBlock     what a REAL beacon at the Core is masked as (client-side) before {@code minStage},
     *                         so no vanilla beam shows until the Monument is complete
     */
    public record BeamSpec(boolean enabled, int minStage, int height, int hueCycleTicks, int particlesPerBlock,
                           double radius, String glassWorld, int glassX, int glassY, int glassZ,
                           boolean hasGlass, int glassCycleTicks,
                           String style, org.bukkit.Material block, double thickness,
                           org.bukkit.Material dormantBlock) {
        /** "beacon" (packet), "display" (glowing BlockDisplay), or "particle". */
        public boolean is(String s) {
            return s.equalsIgnoreCase(style);
        }
    }

    private final Location location;     // Core centre (nullable until configured)
    private final Location particleLoc;  // where ambient Core particles emit (defaults to location)
    private final Map<Integer, Stage> stages; // 1..4
    private final DisplaySpec display;   // nullable
    private final BeamSpec beam;

    public CoreSettings(Location location, Location particleLoc, Map<Integer, Stage> stages, DisplaySpec display,
                        BeamSpec beam) {
        this.location = location;
        this.particleLoc = particleLoc;
        this.stages = stages == null ? Map.of() : Map.copyOf(stages);
        this.display = display;
        this.beam = beam;
    }

    /** @return the optional Core display spec, or null if none is configured. */
    public DisplaySpec display() {
        return display;
    }

    /** @return the color-changing Core beam config (never null; may be disabled). */
    public BeamSpec beam() {
        return beam;
    }

    /** @return the Core centre, or null if not configured. */
    public Location location() {
        return location == null ? null : location.clone();
    }

    /** @return the ambient particle emit point (defaults to the Core centre), or null if neither set. */
    public Location particleLocation() {
        Location base = particleLoc != null ? particleLoc : location;
        return base == null ? null : base.clone();
    }

    public Stage stage(int index) {
        return stages.get(index);
    }

    public Map<Integer, Stage> stages() {
        return stages;
    }
}
