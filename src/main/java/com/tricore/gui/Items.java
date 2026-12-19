package com.tricore.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;

/** Small fluent helpers for building GUI {@link ItemStack}s with Adventure names/lore. */
public final class Items {

    private Items() {
    }

    public static ItemStack of(Material material, Component name, Component... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(name.decoration(TextDecoration.ITALIC, false));
            if (lore.length > 0) {
                List<Component> lines = new ArrayList<>(lore.length);
                for (Component line : lore) lines.add(line.decoration(TextDecoration.ITALIC, false));
                meta.lore(lines);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    public static ItemStack of(Material material, Component name, List<Component> lore) {
        return of(material, name, lore.toArray(new Component[0]));
    }

    /** A player head skinned for {@code owner}, with the given name/lore. */
    public static ItemStack head(OfflinePlayer owner, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        if (item.getItemMeta() instanceof SkullMeta meta) {
            meta.setOwningPlayer(owner);
            meta.displayName(name.decoration(TextDecoration.ITALIC, false));
            if (!lore.isEmpty()) {
                List<Component> lines = new ArrayList<>(lore.size());
                for (Component line : lore) lines.add(line.decoration(TextDecoration.ITALIC, false));
                meta.lore(lines);
            }
            item.setItemMeta(meta);
        }
        return item;
    }
}
