package com.tricore.monument.config;

import org.bukkit.Location;
import org.bukkit.World;

/**
 * An axis-aligned cuboid a player can right-click inside to insert a relic. Coordinates are stored as
 * whole-block bounds (inclusive). The pedestal is a physical structure, so we accept a click on any block
 * inside the region rather than one exact block.
 */
public record InteractionRegion(String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

    /** Builds a region from two corners (in any order), normalising min/max. */
    public static InteractionRegion of(String world, int x1, int y1, int z1, int x2, int y2, int z2) {
        return new InteractionRegion(world,
                Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
    }

    /** True if {@code loc} is inside this region (inclusive) and in the same world. */
    public boolean contains(Location loc) {
        if (loc == null) return false;
        World w = loc.getWorld();
        if (w == null || !w.getName().equals(world)) return false;
        int bx = loc.getBlockX(), by = loc.getBlockY(), bz = loc.getBlockZ();
        return bx >= minX && bx <= maxX && by >= minY && by <= maxY && bz >= minZ && bz <= maxZ;
    }

    /** Centre of the region (useful for debug particles). */
    public Location center(World w) {
        return new Location(w, (minX + maxX) / 2.0 + 0.5, (minY + maxY) / 2.0 + 0.5, (minZ + maxZ) / 2.0 + 0.5);
    }
}
