package com.tricore.ban;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.List;

/**
 * The <b>Ban Hammer</b> — a modified {@link Material#MACE} that bans whoever it kills. It carries
 * Sharpness 20 + Density 20, is unbreakable, and is tagged in its persistent-data container so TriCore can
 * recognise it; it can't be crafted or obtained by normal means. Issue it with {@code /tricore hammer <player>}.
 *
 * <p>The PDC tag ({@code tricore:ban_hammer}) is what {@link BanHammerListener} keys off — the ban trigger is
 * tied to the tag, not to the material/name, so a plain renamed mace never bans anyone.
 */
public final class BanHammer {

    private final NamespacedKey key;

    public BanHammer(Plugin plugin) {
        this.key = new NamespacedKey(plugin, "ban_hammer");
    }

    /** The item's display name — "Ban Hammer" in bold dark red — reused verbatim in the death/kick messages. */
    public static Component displayName() {
        return Component.text("Ban Hammer", NamedTextColor.DARK_RED)
                .decoration(TextDecoration.BOLD, true)
                .decoration(TextDecoration.ITALIC, false);
    }

    /** Builds a fresh Ban Hammer stack. */
    public ItemStack create() {
        ItemStack item = new ItemStack(Material.MACE);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(displayName());
        meta.lore(List.of(
                Component.text("A single strike banishes its victim.", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("Unobtainable · issued by staff only.", NamedTextColor.DARK_GRAY)
                        .decoration(TextDecoration.ITALIC, false)));
        meta.setUnbreakable(true);
        Enchantment sharpness = enchant("sharpness");
        Enchantment density = enchant("density");
        Enchantment windBurst = enchant("wind_burst");
        if (sharpness != null) meta.addEnchant(sharpness, 30, true); // ignoreLevelRestriction = past the vanilla cap
        if (density != null) meta.addEnchant(density, 30, true);
        if (windBurst != null) meta.addEnchant(windBurst, 2, true);
        // Hide the enchantment list on the tooltip (keeps the hammer looking clean/mysterious).
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    /** @return true if {@code item} is a TriCore Ban Hammer (identified purely by its PDC tag). */
    public boolean isHammer(ItemStack item) {
        if (item == null || item.getType() != Material.MACE || !item.hasItemMeta()) return false;
        Byte b = item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.BYTE);
        return b != null && b == (byte) 1;
    }

    /** Resolves a vanilla enchantment from the registry (avoids the churny static-field constants). */
    private static Enchantment enchant(String name) {
        try {
            return RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT)
                    .get(NamespacedKey.minecraft(name));
        } catch (Throwable t) {
            return null;
        }
    }
}
