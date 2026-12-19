package com.tricore.rpg.tome;

import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.SmithingInventory;

import java.util.Map;

/**
 * Applies a post-Netherite <b>tier upgrade</b> through the <b>Smithing Table</b> (REDESIGN §R3 / {@code canon/tiers.md}
 * §3): template slot = a TriCore tier template, base = the weapon, mineral = that tier's dungeon material. The output
 * previews the same weapon at the next tier (identity fully preserved — {@link SmithingTierService}). There is <b>no
 * currency/XP cost</b> — pure physical inputs (template + material), consistent with the barter economy.
 *
 * <p>It reuses {@link SmithingTierService#tryUpgrade} (the one code path, which clones + preserves the real weapon), so
 * the preview and the taken item are identical and the weapon is never replaced. The template + mineral are consumed
 * <b>atomically</b> on take (the vanilla click is cancelled and all mutations happen synchronously in one handler),
 * closing every dupe path. <b>Vanilla smithing is untouched</b> — the listener only engages when the template slot holds
 * a TriCore tier template, so the Diamond→Netherite upgrade and armor trims still behave exactly like vanilla.
 */
public final class SmithingTierListener implements Listener {

    private static final int RESULT_SLOT = 3; // smithing slots: template 0, equipment 1, mineral 2, result 3

    private final SmithingTierService tiers;

    public SmithingTierListener(SmithingTierService tiers) {
        this.tiers = tiers;
    }

    /** Build the preview: template (tier) + weapon + mineral → the same weapon at the next tier. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepare(PrepareSmithingEvent event) {
        SmithingInventory inv = event.getInventory();
        ItemStack template = inv.getInputTemplate();
        if (!tiers.isTierTemplate(template)) return; // not our template → leave vanilla smithing untouched
        SmithingTierService.UpgradeOutcome outcome =
                tiers.tryUpgrade(inv.getInputEquipment(), template, inv.getInputMineral());
        event.setResult(outcome.ok() ? outcome.result() : null);
    }

    /** Take the result atomically (anti-dupe). Only engages for OUR tier-upgrade output. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (!(top instanceof SmithingInventory inv)) return;
        if (event.getRawSlot() != RESULT_SLOT) return; // only the result slot; inputs behave normally

        ItemStack template = inv.getInputTemplate();
        if (!tiers.isTierTemplate(template)) return; // a vanilla smithing take (netherite/trim) → let vanilla handle it

        // From here it's a TriCore tier operation — we own the interaction entirely.
        event.setCancelled(true);
        ItemStack mineral = inv.getInputMineral();
        SmithingTierService.UpgradeOutcome outcome =
                tiers.tryUpgrade(inv.getInputEquipment(), template, mineral);
        if (!outcome.ok() || outcome.result() == null) return; // invalid → nothing to take

        // Place the output first; only consume inputs if it actually landed somewhere (never lose the weapon).
        if (!giveOutput(player, event, outcome.result())) return;

        inv.setInputEquipment(null); // the weapon becomes the output
        consumeOne(inv, 0, template);
        consumeOne(inv, 2, mineral);
        inv.setResult(null);
        player.playSound(player.getLocation(), Sound.BLOCK_SMITHING_TABLE_USE, 0.9f, 1.0f);
        player.updateInventory();
    }

    /** Never let a drag deposit into / craft from the smithing result slot. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getView().getTopInventory() instanceof SmithingInventory)) return;
        if (event.getRawSlots().contains(RESULT_SLOT)) event.setCancelled(true);
    }

    /** Consume exactly one item from smithing input {@code slot}, clearing the slot when it hits zero. */
    private static void consumeOne(SmithingInventory inv, int slot, ItemStack stack) {
        if (stack == null) return;
        int amt = stack.getAmount();
        if (amt <= 1) {
            inv.setItem(slot, null);
        } else {
            stack.setAmount(amt - 1);
            inv.setItem(slot, stack);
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
