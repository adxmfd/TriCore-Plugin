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
 * A dedicated setup wand for the Nature relic's Sanctuary: right-click a block to place the floating "Sanctuary"
 * hologram there. The Sanctuary region itself is the WorldGuard region {@code sanctuary}; this wand only marks it
 * visually. Identity is a PDC tag, independent of the item's look.
 */
public final class SanctuaryWand {

    private final NamespacedKey key;

    public SanctuaryWand(Plugin plugin) {
        this.key = new NamespacedKey(plugin, "sanctuary_wand");
    }

    public ItemStack create() {
        ItemStack item = new ItemStack(Material.OAK_SAPLING);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Sanctuary Marker Wand", NamedTextColor.GREEN)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("Right-click a block: place the Sanctuary hologram there",
                        NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("(the Nature region is the WorldGuard region 'sanctuary')",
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
