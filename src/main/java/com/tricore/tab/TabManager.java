package com.tricore.tab;

import com.tricore.chat.ChatManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;

/**
 * Owns the custom TAB player-list: the shared header/footer banner and every online player's
 * coloured list name (tag + name, sourced from {@link ChatManager#tabName(Player)}).
 *
 * <p>The header and footer are parsed from MiniMessage once per {@link #reload()} and cached behind
 * {@code volatile} references, so the repeating refresh never re-parses config text. Everything else
 * runs on the main thread: {@link #onJoin(Player)} fires from the (synchronous) join listener and
 * {@link #refreshAll()} from a synchronous repeating task. That periodic refresh is what keeps a
 * player's list name current after they change their {@code /chattag} or {@code /chatcolor}.
 *
 * <p>The config snapshot ({@code enabled}, {@code refreshSeconds}) and the running {@code task} are
 * held behind {@code volatile} references too, matching the rest of the plugin's manager style.
 */
public final class TabManager {

    private final JavaPlugin plugin;
    private final ChatManager chat;
    private final MiniMessage mm = MiniMessage.miniMessage();
    /** Optional vanish source: a vanished player's tab entry is never (re)broadcast, so they stay off the list. */
    private volatile com.tricore.vanish.VanishManager vanish;

    // Config snapshot + cached banner. Volatile: written on the main thread (reload) and read by the
    // repeating refresh task; the header/footer are pre-rendered so the loop never touches MiniMessage.
    private volatile boolean enabled;
    private volatile int refreshSeconds;
    private volatile Component header = Component.empty();
    private volatile Component footer = Component.empty();

    /** The repeating refresh task, or {@code null} when stopped. Volatile so {@link #stop()} sees it. */
    private volatile BukkitTask task;

    public TabManager(JavaPlugin plugin, ChatManager chat) {
        this.plugin = plugin;
        this.chat = chat;
        reload();
    }

    public void setVanishManager(com.tricore.vanish.VanishManager vanish) {
        this.vanish = vanish;
    }

    /**
     * Rebuilds the config snapshot from the (already-reloaded) plugin config and re-renders the
     * header/footer banner. Does not (re)start the refresh task — the caller drives the lifecycle via
     * {@link #start()} / {@link #stop()}.
     */
    public void reload() {
        this.enabled = plugin.getConfig().getBoolean("tab.enabled", true);
        // Never let a misconfigured interval schedule a zero/negative-period task.
        this.refreshSeconds = Math.max(1, plugin.getConfig().getInt("tab.refresh-seconds", 5));
        this.header = buildBanner(plugin.getConfig().getStringList("tab.header"));
        this.footer = buildBanner(plugin.getConfig().getStringList("tab.footer"));
    }

    /** Renders a list of MiniMessage lines into one component, joined by newlines (empty -> empty). */
    private Component buildBanner(List<String> lines) {
        if (lines.isEmpty()) return Component.empty();
        return Component.join(JoinConfiguration.newlines(), lines.stream().map(mm::deserialize).toList());
    }

    /**
     * Starts the periodic refresh: cancels any existing task, schedules a synchronous repeating task
     * every {@code refresh-seconds}, and pushes the banner + names once immediately. A no-op when the
     * feature is disabled.
     */
    public void start() {
        if (!enabled) return;
        cancelTask();
        // Sync task: refreshAll touches Bukkit API and must run on the main thread.
        this.task = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshAll, 20L, Math.max(1, refreshSeconds) * 20L);
        refreshAll(); // seed immediately so a running server doesn't wait a full period after reload
    }

    /**
     * Cancels the refresh task and restores every online player's default (vanilla) list name, so the
     * custom formatting is fully torn down on disable/reload.
     */
    public void stop() {
        cancelTask();
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.playerListName(null); // null -> fall back to the player's name
        }
    }

    /**
     * Applies the custom list name and banner to a single player as they join. Called from the join
     * listener; a no-op when the feature is disabled.
     */
    public void onJoin(Player player) {
        if (!enabled) return;
        player.sendPlayerListHeaderAndFooter(header, footer);
        player.playerListName(chat.tabName(player));
    }

    /**
     * Refreshes the list name and banner for every online player. Runs on the main thread from the
     * repeating task. Each player's update is isolated in a {@code try/catch} so one problematic
     * player (e.g. mid-disconnect) can't abort the sweep for everyone else.
     */
    private void refreshAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                player.playerListName(chat.tabName(player));
                player.sendPlayerListHeaderAndFooter(header, footer);
            } catch (Throwable t) {
                plugin.getLogger().warning("Failed to refresh tab list for " + player.getName() + ": " + t.getMessage());
            }
        }
        // Re-enforce vanish visibility AFTER the name updates above (which can re-list a hidden player): staff keep
        // seeing vanished players, regular members never do.
        com.tricore.vanish.VanishManager v = vanish;
        if (v != null) v.reapplyVisibility();
    }

    /** Cancels and clears the refresh task if one is running. */
    private void cancelTask() {
        BukkitTask current = this.task;
        if (current != null) {
            current.cancel();
            this.task = null;
        }
    }
}
