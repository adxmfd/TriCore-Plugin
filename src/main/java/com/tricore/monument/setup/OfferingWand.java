package com.tricore.monument.setup;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.List;

/**
 * A dedicated setup wand for the Fortune relic's Great Offering: <b>left-click</b> a block to make it the Vault
 * where players present offerings (the middle of the Monument plaza is a natural spot). Sets
 * {@code challenges.fortune.vault.*} and drops a floating "The Great Offering" hologram there. Identity is a PDC
 * tag, independent of the item's look.
 */
public final class OfferingWand {

    private final NamespacedKey key;

    public OfferingWand(Plugin plugin) {
        this.key = new NamespacedKey(plugin, "offering_wand");
    }

    public ItemStack create() {
        ItemStack item = new ItemStack(Material.GOLD_BLOCK);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Great Offering Wand", NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("Left-click a block: set the Great Offering Vault there",
                        NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("(players right-click it with the required offering)",
                        NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)));
        meta.setEnchantmentGlintOverride(true); // glow without a real enchantment
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public boolean isWand(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        Byte b = item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.BYTE);
        return b != null && b == (byte) 1;
    }
}
