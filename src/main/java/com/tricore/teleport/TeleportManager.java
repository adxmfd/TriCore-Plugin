package com.tricore.teleport;

import com.tricore.config.Messages;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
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
 * Shared teleport pipeline used by both {@code /home} and accepted {@code /tpa} requests: an
 * optional warm-up (cancellable by moving or taking damage), a post-teleport cooldown, and a
 * confirmation sound. Warm-ups run on main-thread scheduler ticks, so the teleport itself is a
 * plain synchronous call.
 */
public final class TeleportManager {

    public enum CancelReason { MOVE, DAMAGE }

    private final JavaPlugin plugin;
    private final Messages messages;

    private int warmupSeconds;
    private boolean cancelOnMove;
    private boolean cancelOnDamage;
    private int cooldownSeconds;
    private boolean playSound;
    private String soundKey;

    private final Map<UUID, Long> cooldownUntil = new HashMap<>();
    private final Map<UUID, Warmup> warmups = new HashMap<>();

    public TeleportManager(JavaPlugin plugin, Messages messages) {
        this.plugin = plugin;
        this.messages = messages;
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        warmupSeconds = c.getInt("teleport.warmup-seconds", 5);
        cancelOnMove = c.getBoolean("teleport.cancel-on-move", true);
        cancelOnDamage = c.getBoolean("teleport.cancel-on-damage", true);
        cooldownSeconds = c.getInt("teleport.cooldown-seconds", 5);
        playSound = c.getBoolean("teleport.play-sound", true);
        soundKey = c.getString("teleport.sound", "entity.enderman.teleport");
    }

    public void teleport(Player player, Location dest) {
        teleport(player, dest, null);
    }

    /**
     * Begins a teleport for {@code player} to {@code dest}. Honours cooldown and warm-up (with
     * bypass permissions), messaging the player on cooldown/warm-up. {@code onSuccess} runs once,
     * on the main thread, only after the teleport actually completes.
     */
    public void teleport(Player player, Location dest, Runnable onSuccess) {
        if (dest == null) return;
        UUID id = player.getUniqueId();

        if (!player.hasPermission("tricore.teleport.bypass.cooldown")) {
            long now = System.currentTimeMillis();
            long until = cooldownUntil.getOrDefault(id, 0L);
            if (now < until) {
                long remaining = (until - now + 999) / 1000;
                messages.send(player, "teleport.on-cooldown", ph("time", Long.toString(remaining)));
                return;
            }
        }

        boolean bypassWarmup = player.hasPermission("tricore.teleport.bypass.warmup");
        if (warmupSeconds <= 0 || bypassWarmup) {
            doTeleport(player, dest, onSuccess);
            return;
        }

        cancelSilent(id); // replace any in-flight warm-up
        messages.send(player, "teleport.warmup", ph("time", Integer.toString(warmupSeconds)));

        Warmup w = new Warmup();
        w.dest = dest;
        w.onSuccess = onSuccess;
        w.start = player.getLocation().clone();
        w.remaining = warmupSeconds;
        w.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickWarmup(id), 0L, 20L);
        warmups.put(id, w);
    }

    private void tickWarmup(UUID id) {
        Warmup w = warmups.get(id);
        if (w == null) return;
        Player player = Bukkit.getPlayer(id);
        if (player == null || !player.isOnline()) {
            cancelSilent(id);
            return;
        }
        if (w.remaining <= 0) {
            warmups.remove(id);
            w.task.cancel();
            doTeleport(player, w.dest, w.onSuccess);
            return;
        }
        player.sendActionBar(messages.get("teleport.warmup-actionbar", ph("time", Integer.toString(w.remaining))));
        w.remaining--;
    }

    private void doTeleport(Player player, Location dest, Runnable onSuccess) {
        if (dest.getWorld() == null) return;
        if (!player.teleport(dest)) return;
        if (cooldownSeconds > 0 && !player.hasPermission("tricore.teleport.bypass.cooldown")) {
            cooldownUntil.put(player.getUniqueId(), System.currentTimeMillis() + cooldownSeconds * 1000L);
        }
        messages.send(player, "teleport.success");
        if (playSound) playSound(player);
        if (onSuccess != null) onSuccess.run();
    }

    private void playSound(Player player) {
        try {
            Sound sound = Sound.sound(Key.key(soundKey), Sound.Source.MASTER, 1f, 1f);
            player.playSound(sound);
        } catch (Exception ignored) {
            // Invalid sound key in config — silently skip rather than break the teleport.
        }
    }

    // ---- accessors / control used by TeleportListener ----

    public boolean cancelOnMove() { return cancelOnMove; }

    public boolean cancelOnDamage() { return cancelOnDamage; }

    public boolean hasActiveWarmup(UUID id) { return warmups.containsKey(id); }

    public Location warmupStart(UUID id) {
        Warmup w = warmups.get(id);
        return w == null ? null : w.start;
    }

    public void cancelWarmup(UUID id, CancelReason reason) {
        Warmup w = warmups.remove(id);
        if (w == null) return;
        w.task.cancel();
        Player player = Bukkit.getPlayer(id);
        if (player != null) {
            messages.send(player, reason == CancelReason.MOVE ? "teleport.cancelled-move" : "teleport.cancelled-damage");
        }
    }

    /** Cancels without messaging — used on quit and when superseding a warm-up. */
    public void cancelSilent(UUID id) {
        Warmup w = warmups.remove(id);
        if (w != null) w.task.cancel();
    }

    public void shutdown() {
        warmups.values().forEach(w -> w.task.cancel());
        warmups.clear();
    }

    private static final class Warmup {
        BukkitTask task;
        Location dest;
        Location start;
        Runnable onSuccess;
        int remaining;
    }
}
