package com.tricore.rpg.tome;

import com.tricore.rpg.enchant.EnhancedEnchantService;
import com.tricore.rpg.socket.SocketService;
import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Map;

/**
 * TriCore's controlled <b>Anvil</b> handler — the one seam that owns every anvil result touching TriCore gear
 * (canon 2026-09-19: ANVIL = enchants + Tomes; the Smithing Table is reserved for material/tier upgrades). It serves
 * three jobs, all on the same 2-slot UI (left = base, right = addition, slot 2 = result):
 *
 * <ol>
 *   <li><b>Tome application</b> — right slot = a physical Tome → the base weapon with the Tome attached, at an XP
 *       level cost, via {@link TomeService#tryApply} (clone + preserve).</li>
 *   <li><b>Enchantment Upgrade</b> (R4) — right slot = an {@code enchant_upgrade_*} book → raise ONE above-vanilla
 *       enchant level, one step at a time, tier-checked, via {@link EnhancedEnchantService#tryApply} (canon
 *       enchantments.md §5/§6). These PDC-only books can never be applied by a raw vanilla combine.</li>
 *   <li><b>Anti-clamp guard</b> (R4) — for any other anvil op (rename/repair/vanilla book) on a TriCore-enhanced
 *       item, {@link EnhancedEnchantService#protectEnhanced} rebuilds the result so vanilla can never clamp an
 *       enhanced level back to its vanilla max or strip TriCore metadata (canon §6).</li>
 * </ol>
 *
 * <p>Taking one of OUR outputs (Tome / Enchantment Upgrade) is handled <b>manually and atomically</b> — the vanilla
 * click is cancelled and all mutations happen synchronously in one handler, closing every duplication path
 * (shift-click, number-key, double-click, drag, cursor games). A plain vanilla anvil op (rename/repair/book) with no
 * TriCore item involved is left entirely to vanilla.
 */
public final class AnvilTomeListener implements Listener {

    private static final int RESULT_SLOT = 2;

    private final JavaPlugin plugin;
    private final TomeService tomes;
    private final EnhancedEnchantService enchants;
    private final SocketService sockets;

    public AnvilTomeListener(JavaPlugin plugin, TomeService tomes, EnhancedEnchantService enchants,
                             SocketService sockets) {
        this.plugin = plugin;
        this.tomes = tomes;
        this.enchants = enchants;
        this.sockets = sockets;
    }

    private int tomeXpCost() {
        return Math.max(0, plugin.getConfig().getInt("dungeon.rpg.tome.anvil-xp-cost", 10));
    }

    private int enchantXpCost() {
        return Math.max(0, plugin.getConfig().getInt("dungeon.rpg.enchant.anvil-xp-cost", 15));
    }

    private int socketXpCost() {
        return Math.max(0, plugin.getConfig().getInt("dungeon.rpg.socket.anvil-xp-cost", 12));
    }

    /** Build the preview for a Tome application, an Enchantment Upgrade, or the enhanced anti-clamp guard. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepare(PrepareAnvilEvent event) {
        AnvilInventory inv = event.getInventory();
        ItemStack left = inv.getItem(0);
        ItemStack right = inv.getItem(1);
        if (left == null) return;

        String tomeId = tomes.tomeIdOf(right);
        if (tomeId != null) {
            TomeService.ApplyOutcome outcome = tomes.tryApply(left, tomeId);
            if (!outcome.ok() || outcome.result() == null) { event.setResult(null); return; }
            event.setResult(outcome.result());
            setCost(inv, tomeXpCost());
            return;
        }

        String bookId = enchants.upgradeBookIdOf(right);
        if (bookId != null) {
            EnhancedEnchantService.ApplyOutcome outcome = enchants.tryApply(left, bookId);
            if (!outcome.ok() || outcome.result() == null) { event.setResult(null); return; } // we OWN our book's result
            event.setResult(outcome.result());
            setCost(inv, enchantXpCost());
            return;
        }

        // Armor Rune / Stone socket (R8): left = armour, right = a rune_*/stone_* item → the socketed piece.
        String socketId = sockets.socketItemIdOf(right);
        if (socketId != null) {
            SocketService.ApplyOutcome outcome = sockets.tryApply(left, socketId);
            if (!outcome.ok() || outcome.result() == null) { event.setResult(null); return; } // we OWN our socket result
            event.setResult(outcome.result());
            setCost(inv, socketXpCost());
            return;
        }

        // Any other anvil op (rename/repair/vanilla book) — never let it clamp/strip an enhanced item's earned levels.
        ItemStack guarded = enchants.protectEnhanced(event.getResult());
        if (guarded != event.getResult()) event.setResult(guarded);
    }

    /** Take the result atomically (anti-dupe) for OUR outputs (Tome / Enchantment Upgrade). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (!(top instanceof AnvilInventory inv)) return;
        if (event.getRawSlot() != RESULT_SLOT) return; // only the result slot; inputs behave normally

        ItemStack left = inv.getItem(0);
        ItemStack right = inv.getItem(1);
        if (left == null || right == null) return;

        String tomeId = tomes.tomeIdOf(right);
        String bookId = tomeId == null ? enchants.upgradeBookIdOf(right) : null;
        String socketId = (tomeId == null && bookId == null) ? sockets.socketItemIdOf(right) : null;
        if (tomeId == null && bookId == null && socketId == null) return; // a vanilla take → let vanilla handle it

        // From here it's one of OUR operations — own the interaction entirely.
        event.setCancelled(true);
        ItemStack result;
        int cost;
        if (tomeId != null) {
            TomeService.ApplyOutcome o = tomes.tryApply(left, tomeId);
            if (!o.ok() || o.result() == null) return;
            result = o.result();
            cost = tomeXpCost();
        } else if (bookId != null) {
            EnhancedEnchantService.ApplyOutcome o = enchants.tryApply(left, bookId);
            if (!o.ok() || o.result() == null) return;
            result = o.result();
            cost = enchantXpCost();
        } else {
            SocketService.ApplyOutcome o = sockets.tryApply(left, socketId);
            if (!o.ok() || o.result() == null) return;
            result = o.result();
            cost = socketXpCost();
        }

        boolean creative = player.getGameMode() == GameMode.CREATIVE;
        if (!creative && player.getLevel() < cost) {
            player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.7f, 0.6f);
            return; // can't afford — deny (no consumption)
        }

        // Place the output first; only consume inputs if it actually landed somewhere (never lose the item).
        if (!giveOutput(player, event, result)) return;

        inv.setItem(0, null);                                   // the base becomes the output
        int amt = right.getAmount();
        if (amt <= 1) inv.setItem(1, null); else { right.setAmount(amt - 1); inv.setItem(1, right); }
        inv.setItem(RESULT_SLOT, null);
        if (!creative) player.giveExpLevels(-cost);
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 0.8f, 1.0f);
        player.updateInventory();
    }

    /** Never let a drag deposit into / craft from the anvil result slot. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getView().getTopInventory() instanceof AnvilInventory)) return;
        if (event.getRawSlots().contains(RESULT_SLOT)) event.setCancelled(true);
    }

    /** Set the anvil's XP level cost, nudging the max repair cost so the result never reads "Too Expensive". */
    private static void setCost(AnvilInventory inv, int cost) {
        inv.setRepairCost(cost);
        try {
            if (inv.getMaximumRepairCost() <= cost) inv.setMaximumRepairCost(cost + 1);
        } catch (Throwable ignored) {
            // some server builds fix the max; the repair cost is authoritative for the UI regardless
        }
    }

    /** Put {@code out} on the cursor (normal click) or into the inventory/ground (shift-click / occupied cursor). */
    private boolean giveOutput(Player player, InventoryClickEvent event, ItemStack out) {
        ItemStack cursor = event.getCursor();
        boolean cursorEmpty = cursor == null || cursor.getType().isAir();
        if (!event.isShiftClick() && cursorEmpty) {
            player.setItemOnCursor(out);
            return true;
        }
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(out);
        leftover.values().forEach(s -> player.getWorld().dropItemNaturally(player.getLocation(), s));
        return true;
    }
}
