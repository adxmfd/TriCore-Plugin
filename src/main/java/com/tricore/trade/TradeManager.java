package com.tricore.trade;

import com.tricore.config.Messages;
import com.tricore.gui.Items;
import com.tricore.region.RegionGuard;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.tricore.config.Messages.ph;

/**
 * Player-to-player trading. The request phase mirrors {@link com.tricore.tpa.TpaManager} (one outgoing
 * request per sender, expiry, cooldown); accepting opens a per-player {@link TradeHolder} window (never a
 * shared inventory — that is the root dupe class). {@link TradeListener} enforces which slots are
 * editable; this class owns the state machine, the atomic swap, and the idempotent refund.
 *
 * <p>Everything runs on the main thread. Items placed into a window's own-offer slots physically leave
 * the player's real inventory, so nothing is duplicated: a completed trade moves those exact stacks
 * across, and any cancellation (deny, close, disconnect, death, teleport, region-exit, disable) returns
 * each player's own offer to them (dropped at their feet if they're offline or their inventory is full).
 */
public final class TradeManager {

    private final JavaPlugin plugin;
    private final Messages messages;
    private final RegionGuard region;

    // ---- config ----
    private int timeoutSeconds;
    private int cooldownSeconds;

    // ---- request phase (mirrors TpaManager) ----
    private final Map<UUID, Map<UUID, TradeRequest>> incoming = new HashMap<>();
    private final Map<UUID, TradeRequest> outgoing = new HashMap<>();
    private final Map<UUID, Long> cooldownUntil = new HashMap<>();
    private final Map<UUID, BukkitTask> expiryTasks = new HashMap<>();

    // ---- open sessions: both participants' UUIDs map to the same session ----
    private final Map<UUID, TradeSession> active = new HashMap<>();

    public TradeManager(JavaPlugin plugin, Messages messages, RegionGuard region) {
        this.plugin = plugin;
        this.messages = messages;
        this.region = region;
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        timeoutSeconds = c.getInt("trade.request-timeout-seconds", 60);
        cooldownSeconds = c.getInt("trade.request-cooldown-seconds", 5);
    }

    public RegionGuard region() { return region; }
    public TradeSession sessionOf(UUID uuid) { return active.get(uuid); }
    private boolean inTrade(UUID uuid) { return active.containsKey(uuid); }

    // ------------------------------------------------------------------ request phase

    public void request(Player sender, Player target) {
        UUID sid = sender.getUniqueId();
        UUID tid = target.getUniqueId();
        if (sid.equals(tid)) { messages.send(sender, "trade.cannot-self"); return; }
        if (inTrade(sid)) { messages.send(sender, "trade.busy"); return; }
        if (inTrade(tid)) { messages.send(sender, "trade.partner-busy", ph("player", target.getName())); return; }
        if (region.require() && !region.isInRegion(sender.getLocation(), region.id())) {
            messages.send(sender, "trade.not-in-region");
            return;
        }
        if (cooldownSeconds > 0) {
            long now = System.currentTimeMillis();
            long until = cooldownUntil.getOrDefault(sid, 0L);
            if (now < until) {
                messages.send(sender, "trade.on-cooldown", ph("time", Long.toString((until - now + 999) / 1000)));
                return;
            }
        }
        removeOutgoing(sid); // one outgoing request per sender

        TradeRequest req = new TradeRequest(sid, tid, System.currentTimeMillis());
        incoming.computeIfAbsent(tid, k -> new HashMap<>()).put(sid, req);
        outgoing.put(sid, req);
        if (cooldownSeconds > 0) cooldownUntil.put(sid, System.currentTimeMillis() + cooldownSeconds * 1000L);

        messages.send(sender, "trade.request-sent", ph("player", target.getName()), ph("time", Integer.toString(timeoutSeconds)));
        messages.send(target, "trade.request-received", ph("player", sender.getName()));

        if (timeoutSeconds > 0) {
            BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> expire(sid, tid), timeoutSeconds * 20L);
            expiryTasks.put(sid, task);
        }
    }

    private void expire(UUID sid, UUID tid) {
        Map<UUID, TradeRequest> byTarget = incoming.get(tid);
        if (byTarget == null) return;
        if (byTarget.remove(sid) == null) return;
        if (byTarget.isEmpty()) incoming.remove(tid);
        outgoing.remove(sid);
        expiryTasks.remove(sid);
        Player sender = Bukkit.getPlayer(sid);
        if (sender != null) messages.send(sender, "trade.expired-sender", ph("player", nameOf(tid)));
    }

    public void accept(Player target, String senderName) {
        TradeRequest req = find(target, senderName);
        if (req == null) { messages.send(target, "trade.no-pending"); return; }
        Player sender = Bukkit.getPlayer(req.sender());
        if (sender == null || !sender.isOnline()) { removeRequest(req); messages.send(target, "trade.from-not-online"); return; }

        if (inTrade(sender.getUniqueId())) { removeRequest(req); messages.send(target, "trade.partner-busy", ph("player", sender.getName())); return; }
        if (inTrade(target.getUniqueId())) { messages.send(target, "trade.busy"); return; }

        if (region.require()) {
            boolean bothIn = region.isInRegion(sender.getLocation(), region.id())
                    && region.isInRegion(target.getLocation(), region.id());
            if (!bothIn) {
                removeRequest(req);
                messages.send(target, "trade.not-in-region");
                messages.send(sender, "trade.not-in-region");
                return;
            }
        }
        removeRequest(req);

        TradeSession s = new TradeSession(sender.getUniqueId(), target.getUniqueId());
        Inventory wa = buildWindow(s, sender.getUniqueId(), target.getName());
        Inventory wb = buildWindow(s, target.getUniqueId(), sender.getName());
        s.windowA(wa);
        s.windowB(wb);
        active.put(sender.getUniqueId(), s);
        active.put(target.getUniqueId(), s);
        sender.openInventory(wa);
        target.openInventory(wb);
        messages.send(sender, "trade.accepted", ph("player", target.getName()));
        messages.send(target, "trade.accepted", ph("player", sender.getName()));
    }

    public void deny(Player target, String senderName) {
        TradeRequest req = find(target, senderName);
        if (req == null) { messages.send(target, "trade.no-pending"); return; }
        removeRequest(req);
        messages.send(target, "trade.denied-target");
        Player sender = Bukkit.getPlayer(req.sender());
        if (sender != null) messages.send(sender, "trade.denied-sender", ph("player", target.getName()));
    }

    /** {@code /trade cancel}: cancels the caller's live trade if any, else their outstanding request. */
    public void cancelFor(Player p) {
        TradeSession s = active.get(p.getUniqueId());
        if (s != null) { cancel(s, "trade.cancelled"); return; }
        TradeRequest req = removeOutgoing(p.getUniqueId());
        if (req != null) { messages.send(p, "trade.cancelled"); return; }
        messages.send(p, "trade.no-pending");
    }

    // ------------------------------------------------------------------ session: confirm / execute

    /** Called by the listener when a player toggles their confirm button. */
    public void handleConfirm(TradeSession s, UUID viewer) {
        if (s.state() != TradeSession.State.OPEN) return;
        boolean now = !s.confirmed(viewer);
        s.confirmed(viewer, now);
        if (s.bothConfirmed()) {
            s.state(TradeSession.State.EXECUTING); // compare-and-set on the main thread: exactly one execute
            execute(s);
            return;
        }
        repaintStatus(s);
        Player v = Bukkit.getPlayer(viewer);
        if (v != null && now) messages.send(v, "trade.confirmed-wait", ph("player", nameOf(s.other(viewer))));
    }

    /** Called by the listener when a player mutates their own offer: clears BOTH confirms at once, resyncs the mirror next tick. */
    public void onOfferEdited(TradeSession s, UUID editor) {
        if (s.state() != TradeSession.State.OPEN) return;
        s.clearConfirms();       // synchronous — closes the confirm-desync window
        repaintStatus(s);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (s.state() == TradeSession.State.OPEN) {
                resyncMirror(s, editor); // reflect the settled item change in the partner's mirror
                repaintStatus(s);
            }
        });
    }

    /** Atomic swap — one synchronous method, no scheduler gap for a swap to slip through. */
    private void execute(TradeSession s) {
        Player pa = Bukkit.getPlayer(s.a());
        Player pb = Bukkit.getPlayer(s.b());
        boolean ok = pa != null && pa.isOnline() && pa.isValid() && pb != null && pb.isOnline() && pb.isValid();
        if (ok && region.require()) {
            ok = region.isInRegion(pa.getLocation(), region.id()) && region.isInRegion(pb.getLocation(), region.id());
        }
        if (!ok) { cancel(s, "trade.left-region-cancelled"); return; } // refund (offers still in slots)

        List<ItemStack> aItems = takeOffer(s.windowA());
        List<ItemStack> bItems = takeOffer(s.windowB());
        give(pb, aItems);
        give(pa, bItems);
        s.settled(true);
        s.state(TradeSession.State.DONE);
        active.remove(s.a());
        active.remove(s.b());
        closeWindowsNextTick(s);
        messages.send(pa, "trade.completed");
        messages.send(pb, "trade.completed");
    }

    // ------------------------------------------------------------------ cancellation / refund (idempotent)

    /** Cancels a live trade, returning each player's own offer to them. Idempotent via {@code settled}. */
    public void cancel(TradeSession s, String reasonKey) {
        settleCancel(s, reasonKey, null, null);
    }

    /**
     * Cancels because {@code affected} is leaving/dying: that player's offered items are DROPPED at
     * {@code dropLoc} (giving to a quitting/dead inventory would lose them); the partner is refunded
     * normally.
     */
    private void settleCancel(TradeSession s, String reasonKey, UUID affected, Location dropLoc) {
        if (s.settled() || s.state() == TradeSession.State.DONE) return;
        s.settled(true);
        s.state(TradeSession.State.CANCELLED);
        active.remove(s.a());
        active.remove(s.b());
        refund(s.a(), s.windowA(), s.a().equals(affected) ? dropLoc : null);
        refund(s.b(), s.windowB(), s.b().equals(affected) ? dropLoc : null);
        closeWindowsNextTick(s);
        sendCancel(s.a(), reasonKey);
        sendCancel(s.b(), reasonKey);
    }

    private void sendCancel(UUID uuid, String reasonKey) {
        Player p = Bukkit.getPlayer(uuid);
        if (p != null && p.isOnline()) {
            messages.send(p, reasonKey);
            messages.send(p, "trade.items-returned");
        }
    }

    /** Returns a side's own-offer stacks: dropped at {@code dropLoc} if given, else added to an online inventory, else dropped at their feet. */
    private void refund(UUID uuid, Inventory window, Location dropLoc) {
        List<ItemStack> items = takeOffer(window);
        if (items.isEmpty()) return;
        if (dropLoc != null) { dropAll(dropLoc, items); return; }
        Player p = Bukkit.getPlayer(uuid);
        if (p != null && p.isOnline()) give(p, items);
        else if (p != null) dropAll(p.getLocation(), items);
    }

    // ------------------------------------------------------------------ lifecycle

    /** Quit: drop the quitter's request/session cleanly. Their offer is dropped at their location; the partner is refunded. */
    public void handleQuit(Player player) {
        UUID id = player.getUniqueId();
        // request-phase cleanup, exactly like TpaManager.handleQuit
        removeOutgoing(id);
        Map<UUID, TradeRequest> byTarget = incoming.remove(id);
        if (byTarget != null) {
            for (TradeRequest req : byTarget.values()) {
                outgoing.remove(req.sender());
                cancelExpiry(req.sender());
            }
        }
        cooldownUntil.remove(id);

        TradeSession s = active.get(id);
        if (s == null) return;
        settleCancel(s, "trade.cancelled", id, player.getLocation()); // drop quitter's offer at quit loc
    }

    /** Death: cancel and drop the dying player's offer at the death location; refund the partner. */
    public void handleDeath(Player player) {
        TradeSession s = active.get(player.getUniqueId());
        if (s == null) return;
        settleCancel(s, "trade.cancelled", player.getUniqueId(), player.getLocation());
    }

    public void shutdown() {
        expiryTasks.values().forEach(BukkitTask::cancel);
        expiryTasks.clear();
        // Refund every live session to online inventories before the DB drains / server stops.
        for (TradeSession s : new ArrayList<>(active.values())) {
            cancel(s, "trade.cancelled");
        }
    }

    // ------------------------------------------------------------------ window building / painting

    private Inventory buildWindow(TradeSession s, UUID viewer, String partnerName) {
        TradeHolder holder = new TradeHolder(s, viewer);
        Component title = Component.text("Trading with " + partnerName, NamedTextColor.DARK_AQUA);
        Inventory inv = Bukkit.createInventory(holder, 54, title);
        holder.inventory(inv);
        ItemStack divider = Items.of(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "));
        for (int slot : TradeHolder.DIVIDER_SLOTS) inv.setItem(slot, divider);
        ItemStack filler = Items.of(Material.BLACK_STAINED_GLASS_PANE, Component.text(" "));
        for (int slot : TradeHolder.FILLER_SLOTS) inv.setItem(slot, filler);
        inv.setItem(TradeHolder.CONFIRM, confirmButton(false));
        inv.setItem(TradeHolder.CANCEL, cancelButton());
        inv.setItem(TradeHolder.OWN_LAMP, lamp(false, true));
        inv.setItem(TradeHolder.PARTNER_LAMP, lamp(false, false));
        return inv;
    }

    private void repaintStatus(TradeSession s) {
        paintSide(s.windowA(), s.confirmed(s.a()), s.confirmed(s.b()));
        paintSide(s.windowB(), s.confirmed(s.b()), s.confirmed(s.a()));
    }

    private void paintSide(Inventory inv, boolean own, boolean partner) {
        if (inv == null) return;
        inv.setItem(TradeHolder.CONFIRM, confirmButton(own));
        inv.setItem(TradeHolder.OWN_LAMP, lamp(own, true));
        inv.setItem(TradeHolder.PARTNER_LAMP, lamp(partner, false));
    }

    /** Rebuilds the partner's read-only mirror (display clones) from the editor's own-offer slots. */
    private void resyncMirror(TradeSession s, UUID editor) {
        Inventory ew = s.windowOf(editor);
        Inventory pw = s.windowOf(s.other(editor));
        if (ew == null || pw == null) return;
        for (int k = 0; k < TradeHolder.OWN_OFFER_SLOTS.length; k++) {
            ItemStack it = ew.getItem(TradeHolder.OWN_OFFER_SLOTS[k]);
            pw.setItem(TradeHolder.MIRROR_SLOTS[k], it == null ? null : it.clone());
        }
    }

    private ItemStack confirmButton(boolean confirmed) {
        return confirmed
                ? Items.of(Material.RED_CONCRETE, Component.text("Confirmed", NamedTextColor.RED),
                Component.text("Click to un-confirm.", NamedTextColor.GRAY))
                : Items.of(Material.LIME_CONCRETE, Component.text("Confirm Trade", NamedTextColor.GREEN),
                Component.text("Click when you're happy with the offer.", NamedTextColor.GRAY));
    }

    private ItemStack cancelButton() {
        return Items.of(Material.BARRIER, Component.text("Cancel Trade", NamedTextColor.RED),
                Component.text("Returns everyone's items.", NamedTextColor.GRAY));
    }

    private ItemStack lamp(boolean ready, boolean own) {
        return ready
                ? Items.of(Material.LIME_STAINED_GLASS_PANE, Component.text((own ? "You are" : "They are") + " ready", NamedTextColor.GREEN))
                : Items.of(Material.WHITE_STAINED_GLASS_PANE, Component.text((own ? "You are" : "They are") + " still choosing", NamedTextColor.GRAY));
    }

    // ------------------------------------------------------------------ item helpers

    /** Collects (and clears) the own-offer slots of a window as clones — the authoritative offer at execute time. */
    private List<ItemStack> takeOffer(Inventory inv) {
        List<ItemStack> items = new ArrayList<>();
        if (inv == null) return items;
        for (int slot : TradeHolder.OWN_OFFER_SLOTS) {
            ItemStack it = inv.getItem(slot);
            if (it != null && !it.getType().isAir()) items.add(it.clone());
            inv.setItem(slot, null);
        }
        return items;
    }

    private void give(Player p, List<ItemStack> items) {
        if (p == null || items.isEmpty()) return;
        Map<Integer, ItemStack> leftover = p.getInventory().addItem(items.toArray(new ItemStack[0]));
        if (!leftover.isEmpty()) {
            for (ItemStack it : leftover.values()) p.getWorld().dropItemNaturally(p.getLocation(), it);
            messages.send(p, "trade.overflow-dropped");
        }
    }

    private void dropAll(Location loc, List<ItemStack> items) {
        if (loc == null || loc.getWorld() == null) return;
        for (ItemStack it : items) loc.getWorld().dropItemNaturally(loc, it);
    }

    private void closeWindowsNextTick(TradeSession s) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            closeIfViewing(s, s.a());
            closeIfViewing(s, s.b());
        });
    }

    private void closeIfViewing(TradeSession s, UUID uuid) {
        Player p = Bukkit.getPlayer(uuid);
        if (p == null || !p.isOnline()) return;
        if (p.getOpenInventory().getTopInventory().getHolder() instanceof TradeHolder h && h.session() == s) {
            p.closeInventory();
        }
    }

    // ------------------------------------------------------------------ request-index helpers (mirror TpaManager)

    private TradeRequest find(Player target, String senderName) {
        Map<UUID, TradeRequest> byTarget = incoming.get(target.getUniqueId());
        if (byTarget == null || byTarget.isEmpty()) return null;
        if (senderName != null) {
            Player s = Bukkit.getPlayerExact(senderName);
            return s == null ? null : byTarget.get(s.getUniqueId());
        }
        if (byTarget.size() == 1) return byTarget.values().iterator().next();
        return null; // ambiguous — must name the sender
    }

    private void removeRequest(TradeRequest req) {
        Map<UUID, TradeRequest> byTarget = incoming.get(req.target());
        if (byTarget != null) {
            byTarget.remove(req.sender());
            if (byTarget.isEmpty()) incoming.remove(req.target());
        }
        outgoing.remove(req.sender());
        cancelExpiry(req.sender());
    }

    private TradeRequest removeOutgoing(UUID sid) {
        TradeRequest req = outgoing.remove(sid);
        if (req != null) {
            Map<UUID, TradeRequest> byTarget = incoming.get(req.target());
            if (byTarget != null) {
                byTarget.remove(sid);
                if (byTarget.isEmpty()) incoming.remove(req.target());
            }
        }
        cancelExpiry(sid);
        return req;
    }

    private void cancelExpiry(UUID sid) {
        BukkitTask task = expiryTasks.remove(sid);
        if (task != null) task.cancel();
    }

    private static String nameOf(UUID id) {
        Player online = Bukkit.getPlayer(id);
        if (online != null) return online.getName();
        String cached = Bukkit.getOfflinePlayer(id).getName();
        return cached != null ? cached : "someone";
    }
}
