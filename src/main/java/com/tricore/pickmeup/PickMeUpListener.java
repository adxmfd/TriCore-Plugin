package com.tricore.pickmeup;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;

/**
 * Drives the {@link PickMeUpManager} carry state machine from the two triggers the mechanic needs — right-click
 * on an entity, and the sneak toggle — plus quit/death cleanup so a carrier's state never leaks.
 */
public final class PickMeUpListener implements Listener {

    private final Plugin plugin;
    private final PickMeUpManager manager;

    public PickMeUpListener(Plugin plugin, PickMeUpManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractAtEntityEvent event) {
        if (!manager.enabled()) return;
        if (event.getHand() != EquipmentSlot.HAND) return; // main hand only (avoid the off-hand double-fire)
        Player player = event.getPlayer();
        if (!manager.allowedInWorld(player.getWorld())) return;
        Entity target = event.getRightClicked();
        if (manager.isBlocked(target)) return;

        PickMeUpManager.MountState state = manager.stateOf(player);
        boolean emptyHand = player.getInventory().getItemInMainHand().getType().isAir();

        // Drop path: while winding up to throw, right-click the entity you're carrying to set it down gently.
        if (state == PickMeUpManager.MountState.SNEAK_THROW && emptyHand
                && player.getPassengers().contains(target)) {
            manager.dropAll(player);
            manager.stopCharge(player);
            manager.clearState(player);
            event.setCancelled(true);
            return;
        }

        // Pick-up path.
        if (!emptyHand) return;
        if (!player.getPassengers().isEmpty()) return; // already carrying something (one at a time)
        if (!player.isSneaking()) return;              // must be sneaking to pick up
        if (!manager.canPickUp(player, target)) return;
        if (target.getVehicle() != null) { // already carried by someone else (or on a boat/minecart/jockey) — never steal it
            player.sendMessage(manager.msg("<gold>[PickMeUp] <gray>That's already being carried."));
            return;
        }
        if (!target.getPassengers().isEmpty() && !manager.allowStacking()
                && !player.hasPermission("tricore.pickmeup.bypass.nostack")) {
            player.sendMessage(manager.msg("<gold>[PickMeUp] <gray>You can't pick up something that's already carrying something."));
            return;
        }
        manager.setState(player, PickMeUpManager.MountState.SNEAK_MOUNT);
        player.addPassenger(target);
        event.setCancelled(true);
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent event) {
        if (!manager.enabled()) return;
        Player player = event.getPlayer();
        PickMeUpManager.MountState state = manager.stateOf(player);
        if (state == null) return;
        boolean nowSneaking = event.isSneaking();
        switch (state) {
            case SNEAK_MOUNT -> {
                if (!nowSneaking) manager.setState(player, PickMeUpManager.MountState.WALKING);
            }
            case WALKING -> {
                if (nowSneaking) {
                    manager.setState(player, PickMeUpManager.MountState.SNEAK_THROW);
                    // Only start charging if they HOLD sneak past 0.5s — a quick tap is a gentle drop.
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (player.isOnline() && player.isSneaking()
                                && manager.stateOf(player) == PickMeUpManager.MountState.SNEAK_THROW) {
                            manager.startCharge(player);
                        }
                    }, 10L);
                }
            }
            case SNEAK_THROW -> {
                if (!nowSneaking) {
                    if (manager.isCharging(player)) manager.throwAll(player); // charged -> throw
                    else manager.dropAll(player);                             // quick tap -> gentle drop
                    manager.stopCharge(player);
                    manager.clearState(player);
                }
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        manager.cleanup(event.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        manager.cleanup(event.getEntity()); // a carrier who dies drops what they held
    }
}
