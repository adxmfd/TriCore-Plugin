package com.tricore.dungeon.rng;

import com.tricore.dungeon.rng.RngEligibleTargets.Target;
import com.tricore.gui.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The RNG-meter selection menu ({@code canon/rng-meter.md} §7) — a chest GUI on the shared {@link Menu} framework.
 * Lists a dungeon's eligible metered targets with progress %, current chance, and the guaranteed-at-100% note;
 * clicking a row <b>selects</b> it as that dungeon's active target. Nothing is purchased — selection only.
 */
public final class RngMeterMenu {

    private RngMeterMenu() {}

    public static void open(Player p, RngMeterManager rng, String dungeonId) {
        List<Target> targets = rng.eligibleTargets(dungeonId);
        int rows = Math.max(2, Math.min(6, (targets.size() - 1) / 9 + 2));
        Menu menu = new Menu(Component.text("RNG Meter — " + cap(dungeonId), NamedTextColor.DARK_AQUA), rows);
        String selected = rng.selected(p.getUniqueId(), dungeonId);

        int slot = 0;
        for (Target t : targets) {
            double x = rng.progress(p.getUniqueId(), dungeonId, t.itemId());
            boolean isSel = t.itemId().equals(selected);
            double chance = isSel ? rng.chanceFor(p.getUniqueId(), dungeonId, t) : t.category().baseChance();

            ItemStack icon = rng.icon(t.itemId());
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                List<Component> lore = new ArrayList<>();
                lore.add(line("Category: ", cap(t.category().id())));
                lore.add(line("Progress: ", Math.round(x * 100) + "%"));
                lore.add(line(isSel ? "Chance (selected): " : "Base chance: ", (Math.round(chance * 1000) / 10.0) + "%"));
                lore.add(Component.text("Guaranteed at 100%", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
                lore.add(Component.empty());
                lore.add(isSel
                        ? Component.text("▶ Selected", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false)
                        : Component.text("Click to select", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
                meta.lore(lore);
                if (isSel) meta.addEnchant(org.bukkit.enchantments.Enchantment.UNBREAKING, 1, true);
                icon.setItemMeta(meta);
            }
            menu.set(slot++, icon, e -> {
                rng.select(p, dungeonId, t.itemId());
                open(p, rng, dungeonId); // refresh with the new selection marker
            });
        }
        ItemStack filler = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta fm = filler.getItemMeta();
        if (fm != null) {
            fm.displayName(Component.text(" "));
            filler.setItemMeta(fm);
        }
        menu.fillEmpty(filler);
        menu.open(p);
    }

    private static Component line(String label, String value) {
        return Component.text(label, NamedTextColor.GRAY)
                .append(Component.text(value, NamedTextColor.WHITE))
                .decoration(TextDecoration.ITALIC, false);
    }

    private static String cap(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.ROOT);
    }
}
