package com.tricore.monument.effects;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.wrappers.BlockPosition;
import com.comphenix.protocol.wrappers.WrappedBlockData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A real-looking, color-changing beacon beam <b>faked with ProtocolLib packets</b> — no blocks are placed in
 * the world. Per nearby player we send a client-only {@code BLOCK_CHANGE} making the Core block a beacon and
 * the block above it a (cycling) stained-glass pane, so the vanilla client renders a beacon beam tinted that
 * colour. Changing the glass colour changes the beam colour. All ProtocolLib use is guarded, so the module
 * runs fine when ProtocolLib isn't installed (the caller falls back to the glowing-display beam).
 */
public final class BeaconBeamPackets {

    private final Plugin plugin;
    private final boolean available;
    private ProtocolManager pm;

    /** Players currently shown the fake beacon (so we can restore the real blocks for them). */
    private final java.util.Set<UUID> shownTo = ConcurrentHashMap.newKeySet();

    public BeaconBeamPackets(Plugin plugin) {
        this.plugin = plugin;
        boolean ok = false;
        try {
            if (Bukkit.getPluginManager().getPlugin("ProtocolLib") != null) {
                pm = ProtocolLibrary.getProtocolManager();
                ok = pm != null;
            }
        } catch (Throwable t) {
            ok = false;
        }
        this.available = ok;
    }

    public boolean isAvailable() {
        return available;
    }

    /**
     * Shows/refreshes the fake beacon beam for players within {@code radius} of the Core, tinted by
     * {@code glass}. Call periodically; cycle {@code glass} to change the beam colour.
     */
    public void update(Location core, Material glass, double radius) {
        if (!available || core == null || core.getWorld() == null) return;
        World w = core.getWorld();
        double r2 = radius * radius;
        Location above = core.clone().add(0, 1, 0);
        for (Player p : w.getPlayers()) {
            if (p.getLocation().distanceSquared(core) > r2) {
                if (shownTo.remove(p.getUniqueId())) restore(p, core, above); // walked away
                continue;
            }
            sendBlock(p, core, Material.BEACON);
            sendBlock(p, above, glass);
            shownTo.add(p.getUniqueId());
        }
    }

    /**
     * Hides a <b>real</b> beacon's vanilla beam before completion. For players within {@code radius}: if the real
     * Core block is a beacon we send a client-only non-beacon {@code dormant} block (so no beam renders); if the
     * real block already isn't a beacon we leave it alone (and undo any fake beacon we'd previously shown them).
     * Call this on the same cadence as {@link #update} whenever the beam should be off.
     */
    public void mask(Location core, Material dormant, double radius) {
        if (!available || core == null || core.getWorld() == null) return;
        World w = core.getWorld();
        Location above = core.clone().add(0, 1, 0);
        boolean realIsBeacon = w.getBlockAt(core).getType() == Material.BEACON;
        double r2 = radius * radius;
        for (Player p : w.getPlayers()) {
            if (p.getLocation().distanceSquared(core) > r2) {
                if (shownTo.remove(p.getUniqueId())) restore(p, core, above); // walked away
                continue;
            }
            if (realIsBeacon) {
                sendBlock(p, core, dormant);
                sendBlock(p, above, w.getBlockAt(above).getType()); // undo any leftover fake glass
                shownTo.add(p.getUniqueId());
            } else if (shownTo.remove(p.getUniqueId())) {
                restore(p, core, above); // real block isn't a beacon — nothing to hide
            }
        }
    }

    /** Restores the real blocks for everyone we faked to (call when the beam turns off / on disable). */
    public void clearAll(Location core) {
        if (!available || core == null || core.getWorld() == null) {
            shownTo.clear();
            return;
        }
        Location above = core.clone().add(0, 1, 0);
        for (UUID id : shownTo) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) restore(p, core, above);
        }
        shownTo.clear();
    }

    private void restore(Player p, Location core, Location above) {
        World w = core.getWorld();
        if (w == null) return;
        sendBlock(p, core, w.getBlockAt(core).getType());
        sendBlock(p, above, w.getBlockAt(above).getType());
    }

    private void sendBlock(Player p, Location loc, Material mat) {
        try {
            PacketContainer pkt = pm.createPacket(PacketType.Play.Server.BLOCK_CHANGE);
            pkt.getBlockPositionModifier().write(0, new BlockPosition(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()));
            pkt.getBlockData().write(0, WrappedBlockData.createData(mat));
            pm.sendServerPacket(p, pkt);
        } catch (Throwable t) {
            // A single bad packet must never break the effect loop.
            plugin.getLogger().fine("Monument beacon-beam packet failed: " + t);
        }
    }
}
