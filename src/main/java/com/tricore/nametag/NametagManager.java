package com.tricore.nametag;

import com.tricore.chat.ChatManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * Styles the OVERHEAD player nameplate to match the tab list — the chat tag + faction prefix and the player's
 * chat colour, via a per-player scoreboard {@link Team} — and shows each player's health as hearts on the vanilla
 * {@code belowName} slot (an auto-updating {@code health}-criterion objective, rendering "{@code <hp> ❤}").
 *
 * <p>Everything lives on the server's <b>main</b> scoreboard (nothing else in TriCore uses teams/objectives), so
 * it is visible to every player without handing out per-viewer scoreboards. The team prefix/colour are refreshed
 * on a slow timer (like {@link com.tricore.tab.TabManager}) so a {@code /chattag} or {@code /chatcolor} change is
 * reflected above the head too. Main-thread only. The health module ({@code com.tricore.health}) only styles
 * <em>mob</em> nameplates on-hit, so there is no overlap with the player nametags handled here.
 */
public final class NametagManager {

    /** Objective id for the belowName hearts. Kept short (scoreboard ids are length-limited). */
    private static final String HP_OBJECTIVE = "tc_hp";

    private final JavaPlugin plugin;
    private final ChatManager chat;

    private volatile boolean enabled;
    private volatile boolean colorLikeTab;
    private volatile boolean showHearts;
    private volatile int refreshSeconds;
    private volatile BukkitTask task;

    public NametagManager(JavaPlugin plugin, ChatManager chat) {
        this.plugin = plugin;
        this.chat = chat;
        reload();
    }

    public void reload() {
        enabled = plugin.getConfig().getBoolean("nametag.enabled", true);
        colorLikeTab = plugin.getConfig().getBoolean("nametag.color-like-tab", true);
        showHearts = plugin.getConfig().getBoolean("nametag.show-hearts", true);
        refreshSeconds = Math.max(1, plugin.getConfig().getInt("nametag.refresh-seconds", 5));
    }

    private Scoreboard board() {
        return Bukkit.getScoreboardManager().getMainScoreboard();
    }

    /** Sets up the hearts objective, seeds every online player's team, and starts the refresh loop. */
    public void start() {
        if (!enabled) return;
        cancelTask();
        setupHearts();
        this.task = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshAll, 20L, refreshSeconds * 20L);
        refreshAll();
    }

    /** Tears down our teams + the hearts objective so a reload/disable leaves the main scoreboard clean. */
    public void stop() {
        cancelTask();
        for (Player p : Bukkit.getOnlinePlayers()) removeTeam(p.getName());
        Objective obj = board().getObjective(HP_OBJECTIVE);
        if (obj != null) {
            try {
                obj.unregister();
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ hearts (belowName)

    /**
     * (Re)creates the belowName hearts objective. The vanilla {@code health} criterion auto-updates each player's
     * score to their current health (0–20), so no per-tick task is needed; it renders "{@code <hp> ❤}" under the
     * name for nearby viewers. When {@code show-hearts} is off, any existing objective is removed.
     */
    private void setupHearts() {
        Scoreboard sb = board();
        Objective obj = sb.getObjective(HP_OBJECTIVE);
        if (!showHearts) {
            if (obj != null) {
                try {
                    obj.unregister();
                } catch (Throwable ignored) {
                }
            }
            return;
        }
        if (obj == null) {
            obj = sb.registerNewObjective(HP_OBJECTIVE, Criteria.HEALTH, Component.text("❤", NamedTextColor.RED));
        }
        obj.setDisplaySlot(DisplaySlot.BELOW_NAME);
    }

    // ------------------------------------------------------------------ overhead colour (teams)

    public void onJoin(Player player) {
        if (!enabled) return;
        applyTeam(player);
    }

    public void onQuit(Player player) {
        removeTeam(player.getName());
    }

    private void refreshAll() {
        if (!colorLikeTab) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            try {
                applyTeam(p);
            } catch (Throwable t) {
                plugin.getLogger().warning("Nametag refresh failed for " + p.getName() + ": " + t.getMessage());
            }
        }
    }

    /** Puts the player in a personal team whose prefix + colour mirror their tab-list styling. */
    private void applyTeam(Player player) {
        if (!colorLikeTab) return;
        Scoreboard sb = board();
        String name = teamName(player.getName());
        Team team = sb.getTeam(name);
        if (team == null) team = sb.registerNewTeam(name);
        team.prefix(chat.nametagPrefix(player));
        team.color(chat.nametagColor(player));
        if (!team.hasEntry(player.getName())) team.addEntry(player.getName());
    }

    private void removeTeam(String playerName) {
        Team team = board().getTeam(teamName(playerName));
        if (team != null) {
            try {
                team.unregister();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Minecraft usernames are ≤16 chars and unique, so the name itself is a safe scoreboard team key. */
    private static String teamName(String playerName) {
        return playerName;
    }

    private void cancelTask() {
        BukkitTask t = this.task;
        if (t != null) {
            t.cancel();
            this.task = null;
        }
    }
}
