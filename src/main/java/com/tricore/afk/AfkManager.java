package com.tricore.afk;

import com.tricore.chat.ChatManager;
import com.tricore.config.Messages;
import com.tricore.vanish.VanishManager;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.tricore.config.Messages.ph;

/**
 * AFK tracking: a manual {@code /afk} toggle plus automatic AFK after a period of inactivity and an
 * optional idle-kick. "Activity" is a cheap block-coordinate change on move (plus chat/commands/
 * interaction), recorded via {@link #markActivity(Player)}.
 *
 * <p>An {@code [AFK]} marker is shown on the tab list: {@link ChatManager#tabName(Player)} appends
 * {@link #marker()} for AFK players, so it rides the existing periodic tab refresh; toggling also
 * refreshes the player's own list name immediately. Vanished staff never trigger AFK broadcasts, and
 * {@code tricore.afk.exempt} holders are never auto-AFK'd or idle-kicked.
 *
 * <p>All state is mutated on the main thread (the chat listener hops there first), so it is consistent
 * with the periodic scan; the collections are concurrent only so {@link #isAfk(UUID)} can be read from
 * the tab refresh without surprises.
 */
public final class AfkManager {

    private static final String EXEMPT = "tricore.afk.exempt";

    private final JavaPlugin plugin;
    private final Messages messages;
    private final ChatManager chat;
    private final VanishManager vanish;

    private final Set<UUID> afk = ConcurrentHashMap.newKeySet();
    private final java.util.Map<UUID, Long> lastActivity = new ConcurrentHashMap<>();

    // ---- config snapshot ----
    private boolean enabled;
    private int autoAfkSeconds;
    private int idleKickSeconds;
    private int checkSeconds;
    private boolean broadcast;
    private String marker = " <gray>[AFK]</gray>";

    private BukkitTask task;

    public AfkManager(JavaPlugin plugin, Messages messages, ChatManager chat, VanishManager vanish) {
        this.plugin = plugin;
        this.messages = messages;
        this.chat = chat;
        this.vanish = vanish;
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        enabled = c.getBoolean("afk.enabled", true);
        autoAfkSeconds = c.getInt("afk.auto-afk-seconds", 300);
        idleKickSeconds = c.getInt("afk.idle-kick-seconds", 0);
        checkSeconds = Math.max(1, c.getInt("afk.check-seconds", 5));
        broadcast = c.getBoolean("afk.broadcast", true);
        marker = c.getString("afk.tab-marker", " <gray>[AFK]</gray>");
    }

    /** Starts the periodic inactivity scan (no-op when the feature is disabled). */
    public void start() {
        if (!enabled) return;
        cancelTask();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::scan, checkSeconds * 20L, checkSeconds * 20L);
    }

    /** Cancels the scan and clears AFK state (the next tab refresh drops any lingering markers). */
    public void stop() {
        cancelTask();
        afk.clear();
    }

    public boolean isAfk(UUID uuid) { return afk.contains(uuid); }

    /** MiniMessage snippet appended to an AFK player's tab-list name. */
    public String marker() { return marker; }

    // ------------------------------------------------------------------ state changes

    /** Toggles a player's AFK state, using {@code reason} (may be null) when entering AFK. */
    public boolean toggle(Player player, String reason) {
        return setAfk(player, !isAfk(player.getUniqueId()), reason);
    }

    /**
     * Sets a player's AFK state. On a real change it messages the player, broadcasts to others (unless
     * the player is vanished or broadcasts are off), and refreshes their tab name immediately.
     *
     * @return the resulting AFK state.
     */
    public boolean setAfk(Player player, boolean afkState, String reason) {
        UUID id = player.getUniqueId();
        boolean changed = afkState ? afk.add(id) : afk.remove(id);
        if (!changed) return afkState;

        messages.send(player, afkState ? "afk.now-afk" : "afk.no-longer-afk");
        if (broadcast && !(vanish != null && vanish.isVanished(player))) {
            String r = (afkState && reason != null && !reason.isBlank()) ? " — " + reason : "";
            Component msg = messages.get(afkState ? "afk.now-afk-broadcast" : "afk.no-longer-afk-broadcast",
                    ph("player", player.getName()), ph("reason", r));
            broadcastExcept(player, msg);
        }
        refreshTabName(player);
        return afkState;
    }

    /** Records activity for a player and clears their AFK state if they were AFK. Main-thread only. */
    public void markActivity(Player player) {
        lastActivity.put(player.getUniqueId(), System.currentTimeMillis());
        if (afk.contains(player.getUniqueId())) setAfk(player, false, null);
    }

    public void handleJoin(Player player) {
        lastActivity.put(player.getUniqueId(), System.currentTimeMillis());
    }

    public void handleQuit(Player player) {
        afk.remove(player.getUniqueId());
        lastActivity.remove(player.getUniqueId());
    }

    // ------------------------------------------------------------------ scan

    /** Auto-AFK / idle-kick sweep. Runs on the main thread from the repeating task. */
    private void scan() {
        if (autoAfkSeconds <= 0 && idleKickSeconds <= 0) return;
        long now = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.hasPermission(EXEMPT)) continue;
            if (vanish != null && vanish.isVanished(player)) {
                if (isAfk(player.getUniqueId())) setAfk(player, false, null); // never AFK / idle-kicked while vanished
                continue;
            }
            long idleMs = now - lastActivity.getOrDefault(player.getUniqueId(), now);
            if (idleKickSeconds > 0 && idleMs >= idleKickSeconds * 1000L) {
                player.kick(messages.get("afk.kicked"));
                continue;
            }
            if (autoAfkSeconds > 0 && !isAfk(player.getUniqueId()) && idleMs >= autoAfkSeconds * 1000L) {
                setAfk(player, true, null);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private void refreshTabName(Player player) {
        try {
            player.playerListName(chat.tabName(player));
        } catch (Throwable ignored) {
            // tab formatting is best-effort; never let it break an AFK toggle
        }
    }

    private void broadcastExcept(Player exclude, Component message) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.equals(exclude)) p.sendMessage(message);
        }
        Bukkit.getConsoleSender().sendMessage(message);
    }

    private void cancelTask() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }
}
