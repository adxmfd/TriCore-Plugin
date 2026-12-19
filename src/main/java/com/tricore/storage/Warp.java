package com.tricore.storage;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * An immutable server-wide warp. Mirrors {@link Home} but is global (not per-player) and carries the
 * creator and a {@code restricted} flag: a restricted warp additionally requires the per-warp
 * permission {@code tricore.warp.access.<name>}. {@link #toLocation()} resolves the world lazily so a
 * warp pointing at an unloaded/removed world returns {@code null} instead of throwing.
 */
public record Warp(String name, String world, double x, double y, double z, float yaw, float pitch,
                   String createdBy, boolean restricted) {

    public static Warp fromLocation(String name, Location loc, String createdBy, boolean restricted) {
        return new Warp(
                name,
                loc.getWorld().getName(),
                loc.getX(), loc.getY(), loc.getZ(),
                loc.getYaw(), loc.getPitch(),
                createdBy, restricted);
    }

    /** @return the resolved location, or {@code null} if the world is not loaded. */
    public Location toLocation() {
        World w = Bukkit.getWorld(world);
        if (w == null) return null;
        return new Location(w, x, y, z, yaw, pitch);
    }
}
