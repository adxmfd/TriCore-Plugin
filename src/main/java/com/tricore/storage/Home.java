package com.tricore.storage;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * An immutable saved location. {@link #toLocation()} resolves the world lazily so a home
 * that points at an unloaded/removed world simply returns {@code null} instead of throwing.
 */
public record Home(String name, String world, double x, double y, double z, float yaw, float pitch) {

    public static Home fromLocation(String name, Location loc) {
        return new Home(
                name,
                loc.getWorld().getName(),
                loc.getX(), loc.getY(), loc.getZ(),
                loc.getYaw(), loc.getPitch());
    }

    /** @return the resolved location, or {@code null} if the world is not loaded. */
    public Location toLocation() {
        World w = Bukkit.getWorld(world);
        if (w == null) return null;
        return new Location(w, x, y, z, yaw, pitch);
    }
}
