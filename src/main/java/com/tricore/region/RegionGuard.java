package com.tricore.region;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Gates region-restricted features (currently {@code /trade}) on a WorldGuard region. WorldGuard is a
 * soft dependency: {@code com.sk89q.*} types are referenced only inside {@link #isInRegion} AFTER the
 * cached {@code wgPresent} guard and inside a {@code try/catch(Throwable)}, so the JVM never links those
 * classes when WorldGuard is absent (the same discipline as {@code FloodgateHook}). Main-thread only.
 */
public final class RegionGuard {

    private final JavaPlugin plugin;
    private boolean wgPresent;       // cached in reload(); never probed per move-event
    private boolean require;         // trade.region.require
    private String regionId;         // trade.region.id
    private boolean allowIfMissing;  // trade.region.allow-if-wg-missing

    public RegionGuard(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        wgPresent = Bukkit.getPluginManager().isPluginEnabled("WorldGuard");
        require = plugin.getConfig().getBoolean("trade.region.require", true);
        regionId = plugin.getConfig().getString("trade.region.id", "spawn");
        allowIfMissing = plugin.getConfig().getBoolean("trade.region.allow-if-wg-missing", false); // fail-closed
        if (require && !wgPresent) {
            plugin.getLogger().warning("trade.region.require is true but WorldGuard isn't installed — "
                    + "trades are " + (allowIfMissing ? "allowed anywhere" : "blocked") + " (trade.region.allow-if-wg-missing).");
        } else if (wgPresent && require) {
            plugin.getLogger().info("WorldGuard detected — /trade is gated to region '" + regionId + "'.");
        }
    }

    public boolean require() { return require; }
    public String id() { return regionId; }

    /** Gate check using the configured region id. Returns true when region gating is disabled. */
    public boolean allows(Location loc) {
        if (!require) return true;
        return isInRegion(loc, regionId);
    }

    /** True if {@code loc} sits inside a region whose id matches {@code regionId} (case-insensitive). */
    public boolean isInRegion(Location loc, String regionId) {
        if (!wgPresent) return allowIfMissing;              // graceful degrade (fail-closed by default)
        if (loc == null || loc.getWorld() == null) return false;
        try {                                               // catch a present-but-incompatible WorldGuard
            RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
            RegionManager manager = container.get(BukkitAdapter.adapt(loc.getWorld()));
            if (manager == null) return allowIfMissing;     // world not WorldGuard-managed
            RegionQuery query = container.createQuery();
            ApplicableRegionSet set = query.getApplicableRegions(BukkitAdapter.adapt(loc));
            for (ProtectedRegion region : set) {
                if (region.getId().equalsIgnoreCase(regionId)) return true;
            }
            return false;
        } catch (Throwable t) {                             // NoClassDefFoundError / API mismatch
            plugin.getLogger().warning("WorldGuard region check failed (" + t + ") — degrading.");
            return allowIfMissing;
        }
    }
}
