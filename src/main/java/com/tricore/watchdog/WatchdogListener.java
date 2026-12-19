package com.tricore.watchdog;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;

/**
 * Bridges the Bukkit events the {@link WatchdogManager} needs into its check methods. Combat/block events
 * run at {@link EventPriority#MONITOR} with {@code ignoreCancelled} so a check only ever reacts to actions
 * that actually happened (a hit another plugin vetoed, a protected block, etc. never trips a flag).
 */
public final class WatchdogListener implements Listener {

    private final WatchdogManager watchdog;

    public WatchdogListener(WatchdogManager watchdog) {
        this.watchdog = watchdog;
    }

    /** Direct melee hits only — sweep and projectile damage have different geometry and are ignored. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (event.getDamager() instanceof Player attacker) {
            watchdog.handleAttack(attacker, event.getEntity());
        }
    }

    /**
     * Left-clicks on AIR feed the click-per-second (autoclick) counter. Block left-clicks are
     * deliberately excluded: normal fast mining fires a rapid stream of {@code LEFT_CLICK_BLOCK}
     * events and must never be mistaken for an auto-clicker. Actual combat is measured separately
     * from entity-hit events, so PvP auto-click is still caught.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() == org.bukkit.event.block.Action.LEFT_CLICK_AIR) {
            watchdog.handleClick(event.getPlayer());
        }
    }

    /** Positional movement feeds the fly + speed checks (look-only moves are skipped). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        var from = event.getFrom();
        var to = event.getTo();
        if (to == null) return;
        if (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ()) return; // look only
        watchdog.handleMove(event.getPlayer(), from, to);
    }

    /** Successful block breaks feed the nuker check. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        watchdog.handleBlockBreak(event.getPlayer(), event.getBlock());
    }

    // ---- state resets so a legitimate big move is never mistaken for a cheat ----

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        watchdog.grace(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onVelocity(PlayerVelocityEvent event) {
        watchdog.grace(event.getPlayer()); // knockback / explosions / launches
    }

    /** A trident/"spear" riptide launches the player fast + skyward; exempt the arc that follows. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onRiptide(PlayerRiptideEvent event) {
        watchdog.handleRiptide(event.getPlayer(), event.getItem());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        watchdog.grace(event.getEntity()); // respawn teleport handled via grace too
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        watchdog.grace(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        watchdog.unloadPlayer(event.getPlayer().getUniqueId());
    }
}
