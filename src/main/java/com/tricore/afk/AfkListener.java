package com.tricore.afk;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

/**
 * Feeds player activity into {@link AfkManager}. Movement counts only when the player changes block
 * (so merely looking around while AFK doesn't wake them); chat/commands/interaction also count.
 *
 * <p>The {@code /afk} command itself is excluded from the command hook, otherwise the pre-process event
 * would clear AFK a tick before the command re-set it (or double-toggle when leaving AFK).
 */
public final class AfkListener implements Listener {

    private final JavaPlugin plugin;
    private final AfkManager afk;

    public AfkListener(JavaPlugin plugin, AfkManager afk) {
        this.plugin = plugin;
        this.afk = afk;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        afk.handleJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        afk.handleQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return;
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ()) {
            return; // head turn / sub-block wobble — not activity
        }
        afk.markActivity(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        afk.markActivity(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String raw = event.getMessage();
        String stripped = raw.startsWith("/") ? raw.substring(1) : raw;
        String first = stripped.toLowerCase(Locale.ROOT).split(" ")[0];
        // Bukkit also registers the namespaced "tricore:afk" alias; exclude both forms so /afk drives
        // its own toggle (otherwise this hook would clear AFK a tick before the command re-set it).
        if (first.equals("afk") || first.equals("tricore:afk")) return;
        afk.markActivity(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        // Chat fires async; hop to the main thread before mutating AFK state / touching the tab list.
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) afk.markActivity(player);
        });
    }
}
