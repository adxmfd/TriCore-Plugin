package com.tricore.gui;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A chest-style inventory GUI. Being an {@link InventoryHolder}, TriCore's single {@link GuiListener}
 * recognises our menus (any click in one is cancelled) and routes clicks back to the per-slot handler
 * registered here. Menus are cheap and short-lived: build one, populate it, {@link #open(Player)}.
 *
 * <p>All handlers run on the main thread (inventory events are synchronous), so they may touch the
 * Bukkit API and faction state directly.
 */
public class Menu implements InventoryHolder {

    private final Inventory inventory;
    private final Map<Integer, Consumer<InventoryClickEvent>> handlers = new HashMap<>();

    public Menu(Component title, int rows) {
        this.inventory = Bukkit.createInventory(this, Math.max(1, Math.min(6, rows)) * 9, title);
    }

    /** Places an item and (optionally) the click handler invoked when that slot is clicked. */
    public void set(int slot, ItemStack item, Consumer<InventoryClickEvent> onClick) {
        if (slot < 0 || slot >= inventory.getSize()) return;
        inventory.setItem(slot, item);
        if (onClick != null) handlers.put(slot, onClick);
        else handlers.remove(slot);
    }

    /** Places a decorative (non-clickable) item. */
    public void set(int slot, ItemStack item) {
        set(slot, item, null);
    }

    /** Fills every empty slot with {@code filler} (typically grey glass), for a tidy background. */
    public void fillEmpty(ItemStack filler) {
        for (int i = 0; i < inventory.getSize(); i++) {
            if (inventory.getItem(i) == null) inventory.setItem(i, filler);
        }
    }

    public int size() {
        return inventory.getSize();
    }

    /** Dispatches a click to the slot's handler (called by {@link GuiListener}; already cancelled). */
    void handleClick(InventoryClickEvent event) {
        Consumer<InventoryClickEvent> handler = handlers.get(event.getRawSlot());
        if (handler != null) {
            try {
                handler.accept(event);
            } catch (Throwable ignored) {
                // A misbehaving handler must never crash the click tick.
            }
        }
    }

    public void open(Player player) {
        player.openInventory(inventory);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
