package com.tricore.rpg.style;

import com.tricore.item.ItemKeys;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Keeps a TriCore-managed weapon's derived presentation in sync with the <b>vanilla</b> operations that change its
 * enchants or material but that TriCore doesn't own (REDESIGN §R3 review fixes). {@link WeaponStyleService} bakes the
 * Style × Tier attribute-modifier set + the compact enchant block only when a Style/Tome/tier op runs, so two things
 * would otherwise go stale:
 *
 * <ul>
 *   <li><b>Vanilla Diamond→Netherite smithing</b> preserves the item's explicit attribute component, so a styled
 *       Diamond weapon upgraded to Netherite would keep <em>diamond-derived</em> attack damage until re-styled.</li>
 *   <li><b>Vanilla enchant changes</b> (enchanting table / anvil book combine / grindstone) mutate the real enchants
 *       while {@code HIDE_ENCHANTS} stays set — the per-enchant lines are hidden but the compact block is stale, so new
 *       enchants would be invisible (and removed ones would linger).</li>
 * </ul>
 *
 * <p>The fix is a lazy re-derivation: after the player closes an ENCHANTING / ANVIL / GRINDSTONE / SMITHING screen, any
 * managed weapon in their inventory (+ cursor) is {@link WeaponStyleService#refresh}ed (attributes recomputed from the
 * current material, lore + {@code HIDE_ENCHANTS} + glint rebuilt from the real enchants). {@code refresh} no-ops on a
 * non-managed item, so this is cheap and safe; the operations are infrequent. A {@link PlayerItemHeldEvent} refresh of
 * the newly-selected item is a belt-and-suspenders net for any path the close doesn't cover.
 */
public final class ManagedItemRefreshListener implements Listener {

    private final JavaPlugin plugin;
    private final WeaponStyleService styles;
    private final ItemKeys keys;

    public ManagedItemRefreshListener(JavaPlugin plugin, WeaponStyleService styles, ItemKeys keys) {
        this.plugin = plugin;
        this.styles = styles;
        this.keys = keys;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        InventoryType type = event.getInventory().getType();
        if (type != InventoryType.ENCHANTING && type != InventoryType.ANVIL
                && type != InventoryType.GRINDSTONE && type != InventoryType.SMITHING) {
            return;
        }
        if (!(event.getPlayer() instanceof Player player)) return;
        // Next tick: by then the operation has resolved and the item sits in the player's inventory/cursor.
        Bukkit.getScheduler().runTask(plugin, () -> refreshAll(player));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onHeld(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        int slot = event.getNewSlot();
        Bukkit.getScheduler().runTask(plugin, () -> {
            ItemStack held = player.getInventory().getItem(slot);
            if (refreshIfManaged(held)) player.getInventory().setItem(slot, held);
        });
    }

    private void refreshAll(Player player) {
        PlayerInventory inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (refreshIfManaged(it)) inv.setItem(i, it);
        }
        ItemStack cursor = player.getItemOnCursor();
        if (refreshIfManaged(cursor)) player.setItemOnCursor(cursor);
    }

    /** Refresh a TriCore-managed weapon in place; returns true iff it was managed (and thus re-derived). */
    private boolean refreshIfManaged(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        if (!WeaponStyleService.isManagedMeta(meta, keys)) return false; // R8: one shared managed predicate
        styles.refresh(item);
        return true;
    }
}
