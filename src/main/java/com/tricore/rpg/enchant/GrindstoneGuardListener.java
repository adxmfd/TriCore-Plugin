package com.tricore.rpg.enchant;

import com.tricore.item.ItemKeys;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Blocks the <b>grindstone</b> for TriCore-enhanced items (canon {@code enchantments.md} §6): a grindstone disenchant
 * would strip an item's real above-vanilla levels for XP — a data-loss / dupe vector and a metadata-strip. If either
 * grindstone input carries an {@code enhanced_<ench>} legitimacy marker, the operation produces <b>no result</b>, so
 * the earned enhanced levels can never be ground off. Ordinary (non-enhanced) items grind exactly as vanilla.
 */
public final class GrindstoneGuardListener implements Listener {

    private final ItemKeys keys;

    public GrindstoneGuardListener(ItemKeys keys) {
        this.keys = keys;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepare(PrepareGrindstoneEvent event) {
        GrindstoneInventory inv = event.getInventory();
        if (isEnhanced(inv.getItem(0)) || isEnhanced(inv.getItem(1))) {
            event.setResult(null); // refuse: never strip an earned enhanced level for XP
        }
    }

    private boolean isEnhanced(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return false;
        ItemMeta meta = stack.getItemMeta();
        return EnhancedEnchantService.hasMarker(meta, keys);
    }
}
