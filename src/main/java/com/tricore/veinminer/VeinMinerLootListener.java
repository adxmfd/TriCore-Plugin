package com.tricore.veinminer;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.VillagerAcquireTradeEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Makes the {@code tricore:vein_miner} enchantment obtainable naturally:
 * <ul>
 *   <li>as an <b>enchanted book</b> that can roll into freshly generated (unlooted) chest loot in the
 *       Overworld — {@link LootGenerateEvent} only fires when a container rolls its loot table for the
 *       first time, so already-looted chests are never touched;</li>
 *   <li>from an <b>enchanting table</b>, where enchanting a pickaxe has a configurable chance to also
 *       grant VeinMiner — implemented via {@link EnchantItemEvent} so we don't depend on the enchantment
 *       being wired into the vanilla enchanting-table tags.</li>
 * </ul>
 *
 * <p>Both features are gated by config ({@code veinminer.loot.*}, {@code veinminer.enchanting-table.*})
 * and no-op silently if the datapack enchantment hasn't registered yet.
 */
public final class VeinMinerLootListener implements Listener {

    private final VeinMinerManager veinMiner;

    public VeinMinerLootListener(VeinMinerManager veinMiner) {
        this.veinMiner = veinMiner;
    }

    /** Inject a VeinMiner book into fresh chest loot (Overworld chests by default). */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onLootGenerate(LootGenerateEvent event) {
        if (!veinMiner.isLootEnabled()) return;
        if (event.getLootTable() == null) return;

        // Only natural chest loot — excludes entity drops, fishing, block loot, gameplay tables, etc.
        String path = event.getLootTable().getKey().getKey();
        if (!path.startsWith("chests/")) return;

        if (veinMiner.isLootOverworldOnly()) {
            World world = event.getWorld();
            if (world == null || world.getEnvironment() != World.Environment.NORMAL) return;
        }

        if (ThreadLocalRandom.current().nextDouble() >= veinMiner.lootChance()) return;

        ItemStack book = veinMiner.createBook();
        if (book == null) return; // enchantment not registered yet (needs a restart)
        event.getLoot().add(book);
    }

    /** Give enchanting a pickaxe a chance to also roll VeinMiner. */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEnchant(EnchantItemEvent event) {
        if (!veinMiner.isTableEnabled()) return;

        ItemStack item = event.getItem();
        if (item == null || !item.getType().name().endsWith("_PICKAXE")) return;

        if (ThreadLocalRandom.current().nextDouble() >= veinMiner.tableChance()) return;

        Enchantment ench = veinMiner.resolveEnchant();
        if (ench == null) return; // enchantment not registered yet (needs a restart)
        event.getEnchantsToAdd().put(ench, 1);
    }

    /**
     * Let LIBRARIAN villagers offer a VeinMiner book: when a librarian would gain a normal enchanted-book trade
     * (on assignment / level-up), it has a configurable chance to be a VeinMiner book trade instead.
     */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onAcquireTrade(VillagerAcquireTradeEvent event) {
        if (!veinMiner.isVillagerEnabled()) return;
        if (!(event.getEntity() instanceof Villager villager) || !isLibrarian(villager)) return;

        MerchantRecipe orig = event.getRecipe();
        if (orig == null || orig.getResult().getType() != Material.ENCHANTED_BOOK) return; // only ride book trades

        if (ThreadLocalRandom.current().nextDouble() >= veinMiner.villagerChance()) return;

        MerchantRecipe trade = veinMiner.createBookTrade();
        if (trade == null) return; // enchantment not registered yet (needs a restart) — keep the vanilla trade
        event.setRecipe(trade);
    }

    /** Version-robust LIBRARIAN check ({@code Villager.Profession} became a registry type in 1.21). */
    private static boolean isLibrarian(Villager villager) {
        try {
            return "librarian".equals(villager.getProfession().getKey().getKey());
        } catch (Throwable t) {
            return false;
        }
    }
}
