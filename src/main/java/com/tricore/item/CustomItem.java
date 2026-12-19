package com.tricore.item;

import org.bukkit.inventory.ItemStack;

/**
 * A code-backed custom item — the forward-looking hook for items that carry <em>behaviour</em> beyond a plain
 * data {@link CustomItemDef} (e.g. weapons whose archetype handler runs on interaction/hit, or utilities with
 * an active effect). Data-only items (materials, keys, templates) need only a {@link CustomItemDef} in the
 * {@link CustomItemRegistry} and do not implement this interface.
 *
 * <p>Phase-0 skeleton: the contract is intentionally minimal; Phase 2 (weapon dispatcher) fleshes out the
 * behavioural hooks. Identity is always by PDC ({@link ItemKeys#itemId}), never by name/lore/model.
 */
public interface CustomItem {

    /** The registry id (matches {@link CustomItemDef#id()}). */
    String id();

    /** The static definition backing this item. */
    CustomItemDef def();

    /** True if {@code stack} is an instance of this custom item (by PDC identity). */
    boolean matches(ItemStack stack);
}
