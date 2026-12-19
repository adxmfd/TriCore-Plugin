package com.tricore.faction;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/**
 * Marks an inventory as a faction's shared ender chest. Unlike the GUI {@link com.tricore.gui.Menu}
 * holders (whose clicks are always cancelled), this is a real, editable inventory — items can be freely
 * stored and withdrawn. The listener uses the holder to know which faction to persist on close.
 */
public final class FactionEchestHolder implements InventoryHolder {

    private final String factionKey; // lowercased faction name
    private Inventory inventory;

    public FactionEchestHolder(String factionKey) {
        this.factionKey = factionKey;
    }

    public String factionKey() {
        return factionKey;
    }

    void inventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
