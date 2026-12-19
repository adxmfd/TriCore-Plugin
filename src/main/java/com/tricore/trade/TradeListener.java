package com.tricore.trade;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.Location;

/**
 * The anti-dupe core of trading. Only own-offer slots (identified by index, never item type) are
 * editable; every other top-inventory slot, shift-clicks into the window, drags spanning protected
 * slots, and double-click collect are cancelled. Any legitimate offer edit clears both confirmations.
 * Close/quit/death/teleport/region-exit all route to a single idempotent cancel that refunds both sides.
 * See TradeManager for the execute/refund logic; every rule here maps to a red-team dupe vector.
 */
public final class TradeListener implements Listener {

    private final TradeManager manager;

    public TradeListener(TradeManager manager) {
        this.manager = manager;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof TradeHolder holder)) return;
        TradeSession s = holder.session();

        // 1) No edits at all unless the trade is actively OPEN.
        if (s.state() != TradeSession.State.OPEN) { event.setCancelled(true); return; }
        // 2) Double-click "collect all matching" would sweep the mirror too, and creative middle-click
        //    CLONE_STACK would fabricate a copy of any slot — never allow either, anywhere in the window.
        if (event.getAction() == InventoryAction.COLLECT_TO_CURSOR
                || event.getAction() == InventoryAction.CLONE_STACK) { event.setCancelled(true); return; }

        int raw = event.getRawSlot();
        boolean clickedTop = event.getClickedInventory() != null
                && event.getClickedInventory().equals(top);

        if (clickedTop) {
            if (raw == TradeHolder.CONFIRM) {
                event.setCancelled(true);
                manager.handleConfirm(s, holder.viewer());
                return;
            }
            if (raw == TradeHolder.CANCEL) {
                event.setCancelled(true);
                manager.cancel(s, "trade.cancelled");
                return;
            }
            if (TradeHolder.isOwnOffer(raw)) {
                // The only mutable region: let vanilla move the stack, then treat it as an offer edit.
                manager.onOfferEdited(s, holder.viewer());
                return;
            }
            // mirror / divider / lamps / filler — never editable.
            event.setCancelled(true);
            return;
        }

        // Clicked the bottom (player) inventory, or outside.
        if (raw == -999) return; // dropping the cursor into the void: fine, never counted as offered
        if (event.isShiftClick() || event.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY) {
            // A shift-click from the player inventory fans a stack across many top slots (mirror/buttons
            // included). Placing into the offer is done by normal click/drag onto own-offer slots only.
            event.setCancelled(true);
            return;
        }
        // A normal interaction with the player's own inventory never touches the trade window: allow.
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof TradeHolder holder)) return;
        TradeSession s = holder.session();
        if (s.state() != TradeSession.State.OPEN) { event.setCancelled(true); return; }

        int topSize = top.getSize();
        for (int raw : event.getRawSlots()) {
            if (raw < topSize && !TradeHolder.isOwnOffer(raw)) {
                // The gesture touches a protected top slot (mirror/divider/button/filler) — cancel it all.
                event.setCancelled(true);
                return;
            }
        }
        // Drag lands only on own-offer slots and/or the player inventory: allow, then it's an offer edit.
        manager.onOfferEdited(s, holder.viewer());
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof TradeHolder holder)) return;
        TradeSession s = holder.session();
        // Execute already distributed, or a cancel already ran (which closes the partner next tick): no-op.
        if (s.state() == TradeSession.State.EXECUTING || s.state() == TradeSession.State.DONE || s.settled()) return;
        // Closing an OPEN trade window (Esc) is a cancel — refunds both, closes the partner next tick.
        manager.cancel(s, "trade.cancelled");
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player p = event.getPlayer();
        TradeSession s = manager.sessionOf(p.getUniqueId());
        if (s == null || !manager.region().require()) return; // fast reject
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return;
        if (from.getBlockX() == to.getBlockX()
                && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ()) return; // same block — ignore look-only moves
        if (!manager.region().isInRegion(to, manager.region().id())) {
            manager.cancel(s, "trade.left-region-cancelled");
        }
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent event) {
        TradeSession s = manager.sessionOf(event.getPlayer().getUniqueId());
        if (s != null) manager.cancel(s, "trade.left-region-cancelled");
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        manager.handleDeath(event.getEntity());
    }
}
