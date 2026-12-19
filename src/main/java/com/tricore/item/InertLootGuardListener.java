package com.tricore.item;

import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Protects <b>inert dungeon loot</b> from accidental self-destruction. After the 2026-09-26 vanilla-appearance pass,
 * every non-key/non-crown reward renders as a real vanilla {@link org.bukkit.Material} (owner rule: only Keys + Crowns
 * are textured), and several of those Materials are <em>interactable</em> — {@code POISONOUS_POTATO}/{@code SPIDER_EYE}
 * are edible, {@code WRITABLE_BOOK} signs into a different Material, {@code MAP}/{@code GLASS_BOTTLE} convert on use, and
 * {@code WITHER_SKELETON_SKULL}/{@code SCULK}/{@code AMETHYST_CLUSTER} place as blocks. Any of those silently destroys
 * the item's PDC identity ({@code item_id}) — including the five boss hearts/cores that are RNG-meter targets.
 *
 * <p>These loot ids ({@code mat_*} materials + boss trophies, and the inert {@code util_*} carriers) have <b>no</b>
 * intended in-hand behaviour, so this listener denies eating / using / placing them. It is <b>identity-based</b>
 * ({@code item_id} via {@link CustomItemFactory}), so it is Material-agnostic and future-proof: a util that later gains a
 * real right-click action registers its own handler at a lower priority (or is excluded here). Keys, reward chests,
 * tomes, weapons, armour, runes/stones and the Summoning Ring ({@code bossunique_*}) are NOT {@code mat_}/{@code util_}
 * and are therefore untouched.
 */
public final class InertLootGuardListener implements Listener {

    private final CustomItemFactory factory;

    public InertLootGuardListener(CustomItemFactory factory) {
        this.factory = factory;
    }

    /** True for inert loot that must never be eaten / used / placed (materials, boss trophies, util carriers). */
    private boolean isInertLoot(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return false;
        String id = factory.itemId(stack);
        return id != null && (id.startsWith("mat_") || id.startsWith("util_"));
    }

    /** No eating a POISONOUS_POTATO / SPIDER_EYE boss trophy or material. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onConsume(PlayerItemConsumeEvent e) {
        if (isInertLoot(e.getItem())) e.setCancelled(true);
    }

    /**
     * Deny the item's own use (placing a skull/sculk/amethyst block, opening/signing a writable book, filling a bottle,
     * making a map) while leaving the block interaction itself intact (e.g. opening a chest with the item in hand).
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (isInertLoot(e.getItem())) e.setUseItemInHand(Event.Result.DENY);
    }

    /** Belt-and-suspenders for any block-form loot that reaches a BlockPlaceEvent. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onPlace(BlockPlaceEvent e) {
        if (isInertLoot(e.getItemInHand())) e.setCancelled(true);
    }
}
