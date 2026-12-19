package com.tricore.grave;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Turns deaths into graves, drives the grave GUI (clicks are commands — the event is always cancelled, so items
 * can never be deposited or duped), protects grave blocks from explosions, and restores graves when their chunk
 * loads. Combat-log deaths are handled by the combat module, which calls {@link GraveManager#create}.
 */
public final class GraveListener implements Listener {

    private final GraveManager graves;
    private final MiniMessage mm = MiniMessage.miniMessage();

    /** Curse of Vanishing, resolved from the registry (the static Enchantment constant is deprecated on 1.21). */
    private static final org.bukkit.enchantments.Enchantment VANISHING_CURSE =
            org.bukkit.Registry.ENCHANTMENT.get(org.bukkit.NamespacedKey.minecraft("vanishing_curse"));

    public GraveListener(GraveManager graves) {
        this.graves = graves;
    }

    /**
     * HIGHEST so keep-inventory decisions from WorldGuard's keep-inventory region flag and other plugins (applied
     * at NORMAL/HIGH) have already run — otherwise a later keepInventory=true would leave the player their whole
     * inventory AND a full grave copy (a dupe). The dying player's inventory isn't cleared until after the event
     * completes, so snapshotting at this priority is still accurate.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onDeath(PlayerDeathEvent event) {
        if (!graves.enabled()) return;
        if (event.getKeepInventory()) return; // respect keepInventory gamerule / region flags / other keep-drops plugins
        Player p = event.getEntity();
        Map<Integer, ItemStack> items = graves.snapshotInventory(p); // slot-indexed, still intact during the event
        // Curse of Vanishing items are destroyed by vanilla on death — don't let a grave preserve them.
        if (VANISHING_CURSE != null) {
            items.values().removeIf(it -> it != null && it.containsEnchantment(VANISHING_CURSE));
        }
        int xp = graves.captureXp(p);
        if (items.isEmpty() && xp <= 0) return;
        Player killer = p.getKiller();
        Grave g = graves.create(p.getUniqueId(), p.getName(), p.getLocation(), items, xp,
                killer != null ? killer.getUniqueId() : null, killer != null ? killer.getName() : null, "death");
        if (g == null) return;
        event.getDrops().clear();  // the items are in the grave now, not on the ground
        event.setDroppedExp(0);
        p.sendMessage(mm.deserialize("<gray>Your items are in a grave at <white>" + g.x() + ", " + g.y()
                + ", " + g.z() + "<gray>."));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (!graves.enabled()) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) return;
        if (event.getClickedBlock() == null) return;
        Grave g = graves.graveAt(event.getClickedBlock().getLocation());
        if (g == null) return;
        event.setCancelled(true);
        Player p = event.getPlayer();
        if (!graves.canAccess(p, g)) {
            denied(p, g);
            return;
        }
        if (p.isSneaking()) {
            graves.autoLoot(p, g);
        } else {
            graves.open(p, g);
        }
    }

    // ---- GUI: clicks are commands; the event is always cancelled so nothing can be deposited/duped ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof GraveManager.GraveHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p)) return;
        int raw = event.getRawSlot();
        if (raw < 0 || raw >= event.getView().getTopInventory().getSize()) return; // clicked own inventory
        graves.onClick(p, holder.graveId(), raw, event.getView().getTopInventory());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof GraveManager.GraveHolder) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof GraveManager.GraveHolder holder) {
            graves.onClose(holder.graveId());
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (!graves.enabled()) return;
        Grave g = graves.graveAt(event.getBlock().getLocation());
        if (g == null) return;
        Player p = event.getPlayer();
        if (!graves.canAccess(p, g)) {
            event.setCancelled(true);
            denied(p, g);
            return;
        }
        event.setDropItems(false); // don't drop the grave block itself (e.g. a player head)
        graves.breakGrave(g);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (graves.explosionProtect()) shieldGraves(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (graves.explosionProtect()) shieldGraves(event.blockList());
    }

    private void shieldGraves(List<org.bukkit.block.Block> blocks) {
        for (Iterator<org.bukkit.block.Block> it = blocks.iterator(); it.hasNext(); ) {
            Location loc = it.next().getLocation();
            if (graves.graveAt(loc) != null) it.remove();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkLoad(ChunkLoadEvent event) {
        try {
            graves.reconcileChunk(event.getChunk().getWorld(), event.getChunk().getX(), event.getChunk().getZ());
        } catch (Throwable ignored) {
            // never let a grave hiccup break chunk loading
        }
    }

    private void denied(Player p, Grave g) {
        int left = graves.protectionRemaining(g);
        p.sendMessage(mm.deserialize("<red>This grave belongs to <white>" + g.ownerName() + "<red>"
                + (left > 0 ? " — anyone can loot it in <white>" + GraveManager.formatDuration(left) : "") + "."));
    }
}
