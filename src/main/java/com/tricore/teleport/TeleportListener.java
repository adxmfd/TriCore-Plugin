package com.tricore.teleport;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.UUID;

/** Cancels an in-progress teleport warm-up when the player moves a full block or takes damage. */
public final class TeleportListener implements Listener {

    private final TeleportManager teleport;

    public TeleportListener(TeleportManager teleport) {
        this.teleport = teleport;
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!teleport.cancelOnMove()) return;
        UUID id = event.getPlayer().getUniqueId();
        if (!teleport.hasActiveWarmup(id)) return;
        Location start = teleport.warmupStart(id);
        Location to = event.getTo();
        if (start == null) return;
        if (start.getBlockX() != to.getBlockX()
                || start.getBlockY() != to.getBlockY()
                || start.getBlockZ() != to.getBlockZ()) {
            teleport.cancelWarmup(id, TeleportManager.CancelReason.MOVE);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!teleport.cancelOnDamage()) return;
        if (!(event.getEntity() instanceof Player player)) return;
        if (teleport.hasActiveWarmup(player.getUniqueId())) {
            teleport.cancelWarmup(player.getUniqueId(), TeleportManager.CancelReason.DAMAGE);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        teleport.cancelSilent(event.getPlayer().getUniqueId());
    }
}
