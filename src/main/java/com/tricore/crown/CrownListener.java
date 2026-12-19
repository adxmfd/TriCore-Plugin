package com.tricore.crown;

import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Protects crowns and their recipes:
 * <ul>
 *   <li>A crown is built on an inert {@code PAPER} base, and vanilla recipes match ingredients by item type only
 *       (ignoring PDC/components) — so without a guard a crafted crown would be accepted as plain paper by recipes
 *       like fireworks / books / maps and silently consumed. A crown is never a valid ingredient in <em>any</em>
 *       recipe (our crown recipes take raw materials, not crowns), so we simply void any craft that has a crown in
 *       the grid.</li>
 *   <li>A vanilla {@code /minecraft:reload} rebuilds the server recipe manager and drops plugin-added recipes; we
 *       re-register the crown recipes when that happens.</li>
 * </ul>
 */
public final class CrownListener implements Listener {

    private final CrownManager crowns;

    public CrownListener(CrownManager crowns) {
        this.crowns = crowns;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepare(PrepareItemCraftEvent event) {
        if (!crowns.enabled() || event.getRecipe() == null) return;
        if (containsCrown(event.getInventory().getMatrix())) {
            event.getInventory().setResult(null); // a crown can't be used as a crafting ingredient
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!crowns.enabled()) return;
        if (containsCrown(event.getInventory().getMatrix())) event.setCancelled(true); // backstop for shift-click
    }

    @EventHandler
    public void onResourcesReloaded(ServerResourcesReloadedEvent event) {
        if (crowns.enabled()) crowns.registerRecipes(); // datapack reload wiped the recipe manager — re-add ours
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        crowns.discover(event.getPlayer()); // crown recipes show up in the recipe book from first join
    }

    private boolean containsCrown(ItemStack[] matrix) {
        if (matrix == null) return false;
        for (ItemStack it : matrix) {
            if (crowns.isCrown(it)) return true;
        }
        return false;
    }
}
