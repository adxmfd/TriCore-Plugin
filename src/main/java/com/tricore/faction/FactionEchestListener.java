package com.tricore.faction;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.InventoryHolder;

/**
 * Persists a faction's shared ender chest whenever a viewer closes it, so edits survive restarts. The
 * inventory is a single shared instance per faction (all members see the same items live), so saving on
 * each close is idempotent and cheap.
 */
public final class FactionEchestListener implements Listener {

    private final FactionManager factions;

    public FactionEchestListener(FactionManager factions) {
        this.factions = factions;
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof FactionEchestHolder h) {
            factions.saveEchest(h.factionKey());
        }
    }
}
