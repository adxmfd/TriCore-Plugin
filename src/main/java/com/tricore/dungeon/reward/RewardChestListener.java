package com.tricore.dungeon.reward;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Routes a right-click on a reward-chest {@link org.bukkit.entity.Interaction} hitbox to the owning finisher's loot
 * GUI. Main-hand-only (so the off-hand doesn't double-fire); the {@link RewardChestManager} decides whether the
 * clicked entity is actually a reward chest and whether this player has loot in it.
 */
public final class RewardChestListener implements Listener {

    private final RewardChestManager chests;

    public RewardChestListener(RewardChestManager chests) {
        this.chests = chests;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return; // avoid the off-hand double event
        if (chests.handleClick(event.getPlayer(), event.getRightClicked())) {
            event.setCancelled(true);
        }
    }
}
