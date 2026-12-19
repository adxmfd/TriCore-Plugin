package com.tricore.veinminer;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Bridges block breaks into the {@link VeinMinerManager} and handles the per-player toggle. The break
 * handler runs at {@link EventPriority#MONITOR} with {@code ignoreCancelled = true}: the extra vein/area
 * breaks only happen for a real, un-cancelled mine, so a block another plugin protected never triggers
 * vein mining. The toggle handler flips the player's personal on/off preference on a shift + right-click
 * with a VeinMiner pickaxe.
 */
public final class VeinMinerListener implements Listener {

    private final VeinMinerManager veinMiner;

    public VeinMinerListener(VeinMinerManager veinMiner) {
        this.veinMiner = veinMiner;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        veinMiner.handle(event.getPlayer(), event.getBlock());
    }

    /** Shift + right-click with a VeinMiner pickaxe toggles it on/off for that player. */
    @EventHandler(priority = EventPriority.NORMAL)
    public void onToggle(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return; // main hand only (interact fires once per hand)
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        if (!event.getPlayer().isSneaking()) return;
        if (veinMiner.tryToggle(event.getPlayer(), event.getItem())) {
            event.setCancelled(true); // don't also interact with / place against the block
        }
    }
}
