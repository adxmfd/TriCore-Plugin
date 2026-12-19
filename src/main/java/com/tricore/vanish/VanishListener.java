package com.tricore.vanish;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Enforces vanish side-effects: hides current vanishers from joiners, silences the real quit message
 * for a vanished player, and (optionally) stops item pickups and mob targeting while vanished.
 */
public final class VanishListener implements Listener {

    private final VanishManager vanish;

    public VanishListener(VanishManager vanish) {
        this.vanish = vanish;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        vanish.handleJoin(event.getPlayer());
    }

    // HIGH (not MONITOR) so we can still edit the quit message before it is sent.
    @EventHandler(priority = EventPriority.HIGH)
    public void onQuit(PlayerQuitEvent event) {
        if (vanish.isVanished(event.getPlayer())) {
            event.quitMessage(null); // they already "left" when they vanished
        }
        // NB: the vanish flag is cleared in cleanupQuit() at MONITOR — AFTER the Discord bridge's MONITOR
        // handler runs — so it can still tell a real disconnect was of an already-"left" vanished player.
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void cleanupQuit(PlayerQuitEvent event) {
        vanish.handleQuit(event.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (vanish.noPickup() && event.getEntity() instanceof Player player && vanish.isVanished(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent event) {
        if (vanish.noMobTarget() && event.getTarget() instanceof Player player && vanish.isVanished(player)) {
            event.setCancelled(true);
        }
    }
}
