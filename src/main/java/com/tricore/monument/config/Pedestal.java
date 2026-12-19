package com.tricore.monument.config;

import org.bukkit.Location;

import java.util.List;

/**
 * The physical placement of one relic in the world: where players insert it, where the floating display
 * sits, where ambient particles emit, which blocks light up, and the energy-path waypoints toward the Core.
 *
 * <p>Every geometry field may be null/empty until an admin configures it with the setup commands, so the
 * module degrades gracefully (an unconfigured pedestal simply can't be used yet, and logs why).
 */
public final class Pedestal {

    private final String relicId;
    private final int slot;
    private final InteractionRegion region;      // nullable until set up
    private final Location displayLocation;      // nullable until set up
    private final Location particleLocation;     // nullable; falls back to displayLocation
    private final List<LightBlock> lights;       // never null (possibly empty)
    private final List<Location> energyPath;     // never null (possibly empty); ends at/near the Core

    public Pedestal(String relicId, int slot, InteractionRegion region, Location displayLocation,
                    Location particleLocation, List<LightBlock> lights, List<Location> energyPath) {
        this.relicId = relicId;
        this.slot = slot;
        this.region = region;
        this.displayLocation = displayLocation;
        this.particleLocation = particleLocation;
        this.lights = lights == null ? List.of() : List.copyOf(lights);
        this.energyPath = energyPath == null ? List.of() : List.copyOf(energyPath);
    }

    public String relicId() {
        return relicId;
    }

    public int slot() {
        return slot;
    }

    public InteractionRegion region() {
        return region;
    }

    /** @return a defensive copy of the display location, or null if not configured. */
    public Location displayLocation() {
        return displayLocation == null ? null : displayLocation.clone();
    }

    /** @return the particle emit point (defaults to the display location), or null if neither is set. */
    public Location particleLocation() {
        Location base = particleLocation != null ? particleLocation : displayLocation;
        return base == null ? null : base.clone();
    }

    public List<LightBlock> lights() {
        return lights;
    }

    /** @return defensive copies of the energy-path waypoints (pedestal → Core). */
    public List<Location> energyPath() {
        return energyPath.stream().map(Location::clone).toList();
    }

    /** True once the pedestal has the minimum geometry needed to accept a relic (a region + a display point). */
    public boolean isSetUp() {
        return region != null && displayLocation != null;
    }
}
