package com.tricore.monument.config;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Light;

/**
 * One decorative block that changes appearance when its pedestal activates, and/or an invisible light
 * source placed on activation.
 *
 * <ul>
 *   <li>{@code dormant} / {@code active} — a physical block swapped between two materials.</li>
 *   <li>{@code lightLevel > 0} — after activation the block becomes an invisible {@link Material#LIGHT}
 *       block at that level (1–15). This takes precedence over {@code active} so a single entry can be a
 *       pure light source ({@code active: LIGHT} or {@code light-level: 15}).</li>
 * </ul>
 */
public record LightBlock(String world, int x, int y, int z, Material dormant, Material active, int lightLevel) {

    /** Resolves the block in the world, or null if the world isn't loaded. */
    public Block block() {
        World w = org.bukkit.Bukkit.getWorld(world);
        return w == null ? null : w.getBlockAt(x, y, z);
    }

    public Location location() {
        World w = org.bukkit.Bukkit.getWorld(world);
        return w == null ? null : new Location(w, x + 0.5, y + 0.5, z + 0.5);
    }

    /** Applies the active state: an invisible light block at {@code lightLevel}, or the {@code active} material. */
    public void applyActive() {
        Block b = block();
        if (b == null) return;
        if (lightLevel > 0 || active == Material.LIGHT) {
            b.setType(Material.LIGHT, false);
            if (b.getBlockData() instanceof Light light) {
                light.setLevel(Math.max(1, Math.min(15, lightLevel > 0 ? lightLevel : 15)));
                b.setBlockData(light, false);
            }
        } else if (active != null) {
            b.setType(active, false);
        }
    }

    /** Restores the dormant state (or clears an invisible light block to air if no dormant material given). */
    public void applyDormant() {
        Block b = block();
        if (b == null) return;
        if (dormant != null) {
            b.setType(dormant, false);
        } else if (b.getType() == Material.LIGHT) {
            b.setType(Material.AIR, false);
        }
    }
}
