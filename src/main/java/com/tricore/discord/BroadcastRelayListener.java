package com.tricore.discord;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.Set;

/**
 * Mirrors server broadcasts ({@code /bc}, {@code /broadcast}, and their {@code e…}/namespaced aliases) to the
 * server log and the Discord chat channel — no EssentialsX dependency required. Like {@link BanAnnounceListener}
 * this only watches the command; it does <em>not</em> re-broadcast in-game (the broadcast plugin already did),
 * it just relays a copy. Player-typed broadcasts are gated by the {@code essentials.broadcast} permission so a
 * denied command isn't relayed; console broadcasts always relay.
 */
public final class BroadcastRelayListener implements Listener {

    private static final Set<String> BROADCAST_LABELS =
            Set.of("bc", "broadcast", "ebc", "ebroadcast", "bcast");

    private final JavaPlugin plugin;
    private final DiscordBridge bridge;

    public BroadcastRelayListener(JavaPlugin plugin, DiscordBridge bridge) {
        this.plugin = plugin;
        this.bridge = bridge;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        Player p = event.getPlayer();
        // Only relay broadcasts the sender was actually allowed to make.
        if (!p.hasPermission("essentials.broadcast") && !p.isOp()) return;
        handle(event.getMessage(), p.getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onServerCommand(ServerCommandEvent event) {
        CommandSender sender = event.getSender();
        handle(event.getCommand(), sender.getName());
    }

    private void handle(String rawCommand, String senderName) {
        if (rawCommand == null || rawCommand.isBlank()) return;
        String cmd = rawCommand.startsWith("/") ? rawCommand.substring(1) : rawCommand;
        int firstSpace = cmd.indexOf(' ');
        if (firstSpace < 0) return; // command with no message — nothing to relay

        String label = cmd.substring(0, firstSpace).toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) label = label.substring(colon + 1); // strip namespace, e.g. essentials:broadcast
        if (!BROADCAST_LABELS.contains(label)) return;

        String message = strip(cmd.substring(firstSpace + 1).trim());
        if (message.isBlank()) return;

        plugin.getLogger().info("[Broadcast] " + senderName + ": " + message);
        bridge.relayBroadcast(message);
    }

    /** Strips legacy colour codes (&/§) and MiniMessage-style tags so Discord shows clean text. */
    private static String strip(String s) {
        return s.replaceAll("(?i)[&§][0-9a-fk-or]", "")
                .replaceAll("<[^>]+>", "")
                .trim();
    }
}
