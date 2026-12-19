package com.tricore.rpg.guard;

import com.tricore.item.CustomItemFactory;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * The Summoning Ring's interaction listener (owner 2026-09-26: PASSIVE auto-maintain). The Ring is no longer activated:
 * while it is simply carried, {@link GuardManager} keeps the owner's Soul Guards alive on its own central tick. This
 * listener now only (a) hands the {@link CustomItemFactory} matcher to the manager so its tick can detect Ring holders,
 * and (b) intercepts a right-click on the inert Nautilus Shell to give a harmless flavour cue instead of a summon.
 * Identity is by PDC ({@code item_id == }{@link SummoningRingItem#ID}), never name/model — Bedrock/Geyser-safe.
 */
public final class SummoningRingListener implements Listener {

    private final CustomItemFactory factory;
    private final GuardManager guards;

    public SummoningRingListener(CustomItemFactory factory, GuardManager guards) {
        this.factory = factory;
        this.guards = guards;
        guards.attachFactory(factory); // let the manager's tick scan inventories for the Ring (PDC matcher)
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return; // main hand only → no double-fire from the off-hand
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        ItemStack item = event.getItem();
        if (!factory.matches(item, SummoningRingItem.ID)) return; // PDC identity, not name/model

        // The Ring is passive: right-click no longer summons. Cancel the inert Nautilus Shell interaction and give a
        // gentle flavour cue so the click still feels acknowledged.
        event.setCancelled(true);
        guards.notifyPassive(event.getPlayer());
    }
}
