package com.tricore.tpa;

import com.tricore.config.Messages;
import com.tricore.teleport.TeleportManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static com.tricore.config.Messages.ph;

/**
 * Tracks pending teleport requests ({@code /tpa} and {@code /tpahere}) and hands accepted ones off
 * to the shared {@link TeleportManager}. A player may have at most one <em>outgoing</em> request at
 * a time, but any number of <em>incoming</em> ones. All state lives on and is mutated from the main
 * thread, so plain {@link HashMap}s are safe here.
 */
public final class TpaManager {

    private final JavaPlugin plugin;
    private final TeleportManager teleport;
    private final Messages messages;

    /** Optional AFK source, injected after construction, to note when a request target is AFK. */
    private com.tricore.afk.AfkManager afk;

    // ---- config (refreshed by reload) ----
    private int timeoutSeconds;
    private int cooldownSeconds;
    private boolean allowCrossWorld;

    // ---- state ----
    /** target -> (sender -> request): every request currently awaiting the target's decision. */
    private final Map<UUID, Map<UUID, TpaRequest>> incoming = new HashMap<>();
    /** sender -> request: reverse index enforcing "one outgoing request per sender" and quick lookup. */
    private final Map<UUID, TpaRequest> outgoing = new HashMap<>();
    /** sender -> epoch millis until which the sender may not send another request. */
    private final Map<UUID, Long> cooldownUntil = new HashMap<>();
    /** sender -> the scheduled task that expires that sender's outgoing request. */
    private final Map<UUID, BukkitTask> expiryTasks = new HashMap<>();

    public TpaManager(JavaPlugin plugin, TeleportManager teleport, Messages messages) {
        this.plugin = plugin;
        this.teleport = teleport;
        this.messages = messages;
        reload();
    }

    /** Injects the AFK manager so requests can note when the target is AFK. */
    public void setAfkManager(com.tricore.afk.AfkManager afk) {
        this.afk = afk;
    }

    /** Re-reads the {@code tpa.*} settings; safe to call at runtime on config reload. */
    public void reload() {
        var c = plugin.getConfig();
        timeoutSeconds = c.getInt("tpa.request-timeout-seconds", 60);
        cooldownSeconds = c.getInt("tpa.request-cooldown-seconds", 5);
        allowCrossWorld = c.getBoolean("tpa.allow-cross-world", true);
    }

    // -----------------------------------------------------------------
    //  Sending
    // -----------------------------------------------------------------

    public void request(Player sender, Player target, boolean here) {
        UUID sid = sender.getUniqueId();
        UUID tid = target.getUniqueId();

        // Can't teleport to yourself.
        if (sid.equals(tid)) {
            messages.send(sender, "tpa.cannot-self");
            return;
        }

        // Cooldown between requests.
        if (cooldownSeconds > 0) {
            long now = System.currentTimeMillis();
            long until = cooldownUntil.getOrDefault(sid, 0L);
            if (now < until) {
                long remaining = (until - now + 999) / 1000; // round up to whole seconds
                messages.send(sender, "tpa.on-cooldown", ph("time", Long.toString(remaining)));
                return;
            }
        }

        // Optional cross-world restriction.
        if (!allowCrossWorld && sender.getWorld() != target.getWorld()) {
            messages.send(sender, "tpa.cross-world-denied");
            return;
        }

        // Only one outgoing request per sender — silently drop any earlier one.
        removeOutgoing(sid);

        // Register the request in both indexes.
        TpaRequest req = new TpaRequest(sid, tid, here, System.currentTimeMillis());
        incoming.computeIfAbsent(tid, k -> new HashMap<>()).put(sid, req);
        outgoing.put(sid, req);

        // Start the cooldown as soon as the request is sent.
        if (cooldownSeconds > 0) {
            cooldownUntil.put(sid, System.currentTimeMillis() + cooldownSeconds * 1000L);
        }

        // Notify both parties.
        messages.send(sender, "tpa.request-sent",
                ph("player", target.getName()),
                ph("time", Integer.toString(timeoutSeconds)));
        messages.send(target, here ? "tpa.request-received-here" : "tpa.request-received",
                ph("player", sender.getName()));

        // Let the sender know if the target is currently AFK (they may be slow to respond).
        if (afk != null && afk.isAfk(tid)) {
            messages.send(sender, "tpa.target-afk", ph("player", target.getName()));
        }

        // Schedule expiry (0 == never expires).
        if (timeoutSeconds > 0) {
            BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> expire(sid, tid), timeoutSeconds * 20L);
            expiryTasks.put(sid, task);
        }
    }

    /** Fired by the scheduler; drops the request if it is still pending and tells the sender. */
    private void expire(UUID sid, UUID tid) {
        Map<UUID, TpaRequest> byTarget = incoming.get(tid);
        if (byTarget == null) return;
        TpaRequest req = byTarget.get(sid);
        if (req == null) return; // already accepted/denied/cancelled — nothing to do

        byTarget.remove(sid);
        if (byTarget.isEmpty()) incoming.remove(tid);
        outgoing.remove(sid);
        expiryTasks.remove(sid); // this task is the one firing; just forget it

        Player sender = Bukkit.getPlayer(sid);
        if (sender != null) {
            messages.send(sender, "tpa.expired-sender", ph("player", nameOf(tid)));
        }
    }

    // -----------------------------------------------------------------
    //  Accepting / denying
    // -----------------------------------------------------------------

    public void accept(Player target, String senderName) {
        TpaRequest req = find(target, senderName);
        if (req == null) {
            messages.send(target, "tpa.no-pending");
            return;
        }

        Player sender = Bukkit.getPlayer(req.sender());
        if (sender == null || !sender.isOnline()) {
            // The requester logged off before we could act — drop it.
            removeRequest(req);
            messages.send(target, "tpa.from-not-online");
            return;
        }

        // Remove up front so a new request can be issued while the teleport warms up.
        removeRequest(req);

        // Work out who moves where.
        final Player mover;
        final Location dest;
        if (req.here()) {
            // /tpahere: the target travels to the sender.
            mover = target;
            dest = sender.getLocation();
        } else {
            // /tpa: the sender travels to the target.
            mover = sender;
            dest = target.getLocation();
        }

        // Confirmations fire only after the teleport actually completes (post warm-up).
        teleport.teleport(mover, dest, () -> {
            messages.send(target, "tpa.accepted-target");
            messages.send(sender, "tpa.accepted-sender", ph("player", target.getName()));
        });
    }

    public void deny(Player target, String senderName) {
        TpaRequest req = find(target, senderName);
        if (req == null) {
            messages.send(target, "tpa.no-pending");
            return;
        }

        removeRequest(req);

        messages.send(target, "tpa.denied-target");
        Player sender = Bukkit.getPlayer(req.sender());
        if (sender != null) {
            messages.send(sender, "tpa.denied-sender", ph("player", target.getName()));
        }
    }

    public void cancel(Player sender) {
        TpaRequest req = removeOutgoing(sender.getUniqueId());
        if (req == null) {
            messages.send(sender, "tpa.no-outgoing");
            return;
        }
        messages.send(sender, "tpa.cancelled");
    }

    // -----------------------------------------------------------------
    //  Lifecycle
    // -----------------------------------------------------------------

    /** Drops every request involving this player (incoming or outgoing) plus their cooldown. */
    public void handleQuit(Player player) {
        UUID id = player.getUniqueId();

        // Any request this player sent.
        removeOutgoing(id);

        // Any requests addressed to this player — clean each sender's index/expiry too.
        Map<UUID, TpaRequest> byTarget = incoming.remove(id);
        if (byTarget != null) {
            for (TpaRequest req : byTarget.values()) {
                outgoing.remove(req.sender());
                cancelExpiry(req.sender());
            }
        }

        cooldownUntil.remove(id);
    }

    /** Cancels every outstanding expiry task; call on plugin disable. */
    public void shutdown() {
        expiryTasks.values().forEach(BukkitTask::cancel);
        expiryTasks.clear();
    }

    // -----------------------------------------------------------------
    //  Helpers
    // -----------------------------------------------------------------

    /**
     * Resolves the request {@code target} should act on. With a {@code senderName} we match that
     * (online) sender by name; without one we accept only when exactly one request is pending —
     * anything ambiguous (or none) returns {@code null} so the caller reports "no pending".
     */
    private TpaRequest find(Player target, String senderName) {
        Map<UUID, TpaRequest> byTarget = incoming.get(target.getUniqueId());
        if (byTarget == null || byTarget.isEmpty()) return null;

        if (senderName != null) {
            Player s = Bukkit.getPlayerExact(senderName); // case-insensitive, online only
            return s == null ? null : byTarget.get(s.getUniqueId());
        }
        if (byTarget.size() == 1) {
            return byTarget.values().iterator().next();
        }
        return null; // ambiguous — the target must name the sender
    }

    /** Removes a specific request from every index and cancels its expiry task. */
    private void removeRequest(TpaRequest req) {
        Map<UUID, TpaRequest> byTarget = incoming.get(req.target());
        if (byTarget != null) {
            byTarget.remove(req.sender());
            if (byTarget.isEmpty()) incoming.remove(req.target());
        }
        outgoing.remove(req.sender());
        cancelExpiry(req.sender());
    }

    /** Removes (if present) the sender's single outgoing request, returning it, and cancels expiry. */
    private TpaRequest removeOutgoing(UUID sid) {
        TpaRequest req = outgoing.remove(sid);
        if (req != null) {
            Map<UUID, TpaRequest> byTarget = incoming.get(req.target());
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

    /** Best-effort display name for a UUID; falls back to the cached offline name. */
    private static String nameOf(UUID id) {
        Player online = Bukkit.getPlayer(id);
        if (online != null) return online.getName();
        String cached = Bukkit.getOfflinePlayer(id).getName();
        return cached != null ? cached : "someone";
    }
}
