package com.tricore.region;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.association.RegionAssociable;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.bukkit.Bukkit;
import org.bukkit.Location;

/**
 * Read-only WorldGuard PVP-flag lookups for the combat-tag system. WorldGuard is a soft dependency: every
 * {@code com.sk89q.*} type is referenced only after the cached {@link #available()} guard and inside a
 * {@code try/catch(Throwable)}, so the JVM never links those classes when WorldGuard is absent (the same
 * discipline as {@link RegionGuard}). Main-thread only.
 */
public final class PvpRegions {

    private boolean wgPresent; // cached in reload(); never probed per move-event

    public PvpRegions() {
        reload();
    }

    public void reload() {
        wgPresent = Bukkit.getPluginManager().isPluginEnabled("WorldGuard");
    }

    public boolean available() {
        return wgPresent;
    }

    /** True if PvP is explicitly DENIED by WorldGuard at this location (i.e. a "safe zone"). */
    public boolean isPvpDenied(Location loc) {
        if (!wgPresent || loc == null || loc.getWorld() == null) return false;
        try {
            RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
            RegionQuery query = container.createQuery();
            StateFlag.State state = query.queryState(
                    BukkitAdapter.adapt(loc), (RegionAssociable) null, Flags.PVP);
            return state == StateFlag.State.DENY;
        } catch (Throwable t) {
            return false; // WorldGuard absent or API-incompatible — treat as not a safe zone
        }
    }
}
