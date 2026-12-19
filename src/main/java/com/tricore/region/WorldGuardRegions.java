package com.tricore.region;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.util.BoundingBox;

/**
 * Read-only lookups of WorldGuard regions by id. WorldGuard is a soft dependency: every {@code com.sk89q.*}
 * type is referenced only inside methods, behind the {@link #available()} guard and a {@code try/catch(Throwable)},
 * so the JVM never links those classes when WorldGuard is absent (the same discipline as {@link RegionGuard}).
 * Main-thread only.
 */
public final class WorldGuardRegions {

    private WorldGuardRegions() {
    }

    /** A resolved region: its world plus an axis-aligned bounding box (max is +1 so the far block is included). */
    public record Bounds(World world, BoundingBox box) {
    }

    public static boolean available() {
        return Bukkit.getPluginManager().isPluginEnabled("WorldGuard");
    }

    /** Finds the first region across all loaded worlds whose id matches {@code regionId} (case-insensitive). */
    public static Bounds find(String regionId) {
        if (regionId == null || !available()) return null;
        try {
            RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
            for (World w : Bukkit.getWorlds()) {
                RegionManager rm = container.get(BukkitAdapter.adapt(w));
                if (rm == null) continue;
                // WorldGuard stores ids lowercased, so getRegion() is an O(1) map lookup for the common case;
                // only fall back to an id-scan (case-insensitive) if that misses.
                ProtectedRegion r = rm.getRegion(regionId.toLowerCase(java.util.Locale.ROOT));
                if (r == null) {
                    for (ProtectedRegion cand : rm.getRegions().values()) {
                        if (cand.getId().equalsIgnoreCase(regionId)) {
                            r = cand;
                            break;
                        }
                    }
                }
                if (r != null) {
                    BlockVector3 mn = r.getMinimumPoint();
                    BlockVector3 mx = r.getMaximumPoint();
                    BoundingBox box = new BoundingBox(mn.x(), mn.y(), mn.z(),
                            mx.x() + 1, mx.y() + 1, mx.z() + 1);
                    return new Bounds(w, box);
                }
            }
        } catch (Throwable ignored) {
            // WorldGuard absent or API-incompatible — treat as not found.
        }
        return null;
    }

    /** True if {@code (x,y,z)} in {@code world} lies inside the region named {@code regionId}. */
    public static boolean contains(World world, String regionId, int x, int y, int z) {
        if (world == null || regionId == null || !available()) return false;
        try {
            RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
            RegionManager rm = container.get(BukkitAdapter.adapt(world));
            if (rm == null) return false;
            ProtectedRegion r = rm.getRegion(regionId);
            if (r == null) {
                for (ProtectedRegion cand : rm.getRegions().values()) {
                    if (cand.getId().equalsIgnoreCase(regionId)) {
                        r = cand;
                        break;
                    }
                }
            }
            return r != null && r.contains(x, y, z);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
