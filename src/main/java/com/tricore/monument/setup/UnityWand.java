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
 * A dedicated setup wand for the Relic of Unity — separate from the relic/Core {@link MonumentWand} so each
 * system has its own tool. Right-click places a Unity spot; shift + right-click places a Bond Point (both at
 * your current position). Identity is a PDC tag, independent of the item's look.
 */
public final class UnityWand {

    private final NamespacedKey key;

    public UnityWand(Plugin plugin) {
        this.key = new NamespacedKey(plugin, "unity_wand");
    }

    public ItemStack create() {
        ItemStack item = new ItemStack(Material.AMETHYST_SHARD);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Unity Setup Wand", NamedTextColor.LIGHT_PURPLE)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("Right-click: add a Unity spot", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Shift + Right-click: add a Bond Point", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("(placed at your current position)", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)));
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
