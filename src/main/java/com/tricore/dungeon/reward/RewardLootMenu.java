package com.tricore.dungeon.reward;

import com.tricore.gui.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;
import java.util.UUID;

/**
 * The per-finisher reward-chest GUI ({@code dungeons-design.md} Milestone D): a chest inventory showing this player's
 * randomized loot. Clicking an item claims it (the {@link RewardChestManager} delivers it + refreshes); a "Take all"
 * button empties the chest. {@link com.tricore.gui.GuiListener} cancels raw clicks globally, so the manager performs
 * the actual inventory move.
 *
 * <p><b>R8 pagination:</b> the 6–12 weighted reward rolls plus the guaranteed base materials can exceed a compact
 * chest, so the menu paginates — {@link #ITEM_SLOTS_FULL} loot slots per page (a full 6-row inventory with the last
 * row reserved for Prev / page / Take All / Next), Prev/Next buttons for extra pages. Small hauls still use a compact
 * inventory. <b>Take All always claims the player's entire loot list</b>, including any rolls not visible on the
 * current page, so nothing can be stranded off-page.
 */
public final class RewardLootMenu {

    /** Loot slots on a full (6-row) page — rows 0..4; the last row (45..53) holds the controls. */
    private static final int ITEM_SLOTS_FULL = 45;

    private RewardLootMenu() {}

    public static void open(Player p, RewardChestManager mgr, UUID instanceId, String title, TextColor color,
                            List<ItemStack> loot, int page) {
        int pages = Math.max(1, (int) Math.ceil(loot.size() / (double) ITEM_SLOTS_FULL));
        int pg = Math.max(0, Math.min(page, pages - 1));

        int rows;
        int itemSlots;
        if (pages == 1) {
            int lootRows = Math.max(1, (int) Math.ceil(loot.size() / 9.0));
            rows = Math.min(6, lootRows + 1); // one trailing control row
            itemSlots = (rows - 1) * 9;
        } else {
            rows = 6;
            itemSlots = ITEM_SLOTS_FULL;
        }
        Menu menu = new Menu(Component.text(title, color).decoration(TextDecoration.ITALIC, false), rows);

        int start = pg * itemSlots;
        int slot = 0;
        for (int i = start; i < loot.size() && slot < itemSlots; i++, slot++) {
            final ItemStack ref = loot.get(i);
            menu.set(slot, ref, e -> mgr.claimOne(p, instanceId, ref));
        }

        int ctl = (rows - 1) * 9; // first slot of the control row
        if (loot.isEmpty()) {
            menu.set(ctl + 4, label(Material.GRAY_DYE, "§7Claimed", "§8Nothing left to take."));
        } else {
            menu.set(ctl + 2, label(Material.HOPPER, "§a§lTake All", "§7Claim every reward at once."),
                    e -> mgr.claimAll(p, instanceId));
            if (pages > 1) {
                final int cur = pg;
                if (pg > 0) {
                    menu.set(ctl, label(Material.ARROW, "§ePrevious Page", "§7Page " + cur + " of " + pages),
                            e -> mgr.openMenu(p, instanceId, cur - 1));
                }
                menu.set(ctl + 4, label(Material.PAPER, "§fPage " + (pg + 1) + " / " + pages,
                        "§7Take All grabs every page."));
                if (pg < pages - 1) {
                    menu.set(ctl + 8, label(Material.ARROW, "§eNext Page", "§7Page " + (cur + 2) + " of " + pages),
                            e -> mgr.openMenu(p, instanceId, cur + 1));
                }
            }
        }
        menu.fillEmpty(label(Material.GRAY_STAINED_GLASS_PANE, " ", null));
        menu.open(p);
    }

    private static ItemStack label(Material mat, String name, String lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta m = it.getItemMeta();
        if (m != null) {
            m.displayName(Component.text(name).decoration(TextDecoration.ITALIC, false));
            if (lore != null) m.lore(List.of(Component.text(lore, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
            it.setItemMeta(m);
        }
        return it;
    }
}
