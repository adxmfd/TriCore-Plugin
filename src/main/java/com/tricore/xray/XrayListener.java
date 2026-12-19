package com.tricore.xray;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Bridges Bukkit block-break and quit events into the {@link XrayManager}.
 *
 * <p>Breaks are observed at {@link EventPriority#MONITOR} with {@code ignoreCancelled = true}: the
 * alert must reflect what actually happened, so we run last and only for breaks no other plugin
 * (protection, WorldGuard, …) vetoed.
 */
public final class XrayListener implements Listener {

    private final XrayManager xray;

    public XrayListener(XrayManager xray) {
        this.xray = xray;
    }

    /** Fires after a successful, un-cancelled block break so the miner and location are final. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        xray.handleBreak(event.getPlayer(), event.getBlock());
    }

    /** Evicts the player's session counts when they disconnect. */
    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        xray.unloadPlayer(event.getPlayer().getUniqueId());
    }
}
