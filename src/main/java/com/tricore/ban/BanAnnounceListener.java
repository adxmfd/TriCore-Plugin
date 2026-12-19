package com.tricore.ban;

import com.tricore.config.Messages;
import com.tricore.discord.DiscordBridge;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.tricore.config.Messages.ph;

/**
 * Announces EssentialsX / vanilla bans in-game and to Discord — no EssentialsX dependency required.
 *
 * <p>A ban command ({@code /ban}, {@code /tempban}, {@code /banip}, {@code /ban-ip}, and their
 * {@code e…}/namespaced aliases) only <em>triggers</em> detection; the authoritative signal is a change
 * in the server {@link BanList}. We snapshot the ban list when the command is typed (before it executes)
 * and re-check a short moment later, acting only on a genuine <em>new</em> ban. This is source-agnostic
 * and immune to failed/permission-denied commands, re-bans of an already-banned target, and command
 * aliases — and it cleanly separates player bans (profile list) from IP bans (IP list) so each is logged
 * to its own Discord channel.
 *
 * <p>Player bans broadcast the {@code ban.hammer} message + a lightning sound to everyone online and log
 * to the player-ban channel; IP bans log to the IP-ban channel (and any online player kicked by the IP
 * ban still gets the in-game hammer). All in-game output is gated by {@code ban-announce.*}; the Discord
 * logs depend only on their channel ids being set.
 */
public final class BanAnnounceListener implements Listener {

    /** Ticks to wait after the command before checking the ban list (covers online + async offline bans). */
    private static final long CHECK_DELAY_TICKS = 40L; // ~2s

    private static final Set<String> PLAYER_BAN_LABELS = Set.of("ban", "eban", "tempban", "etempban");
    private static final Set<String> IP_BAN_LABELS =
            Set.of("banip", "ebanip", "ban-ip", "tempbanip", "etempbanip", "banipsilent");

    private final JavaPlugin plugin;
    private final Messages messages;
    private final DiscordBridge bridge;

    public BanAnnounceListener(JavaPlugin plugin, Messages messages, DiscordBridge bridge) {
        this.plugin = plugin;
        this.messages = messages;
        this.bridge = bridge;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        handle(event.getMessage(), event.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onServerCommand(ServerCommandEvent event) {
        handle(event.getCommand(), event.getSender().getName());
    }

    // ------------------------------------------------------------------ detection

    private void handle(String rawCommand, String bannerName) {
        if (rawCommand == null || rawCommand.isBlank()) return;
        String cmd = rawCommand.startsWith("/") ? rawCommand.substring(1) : rawCommand;
        String[] tokens = cmd.trim().split("\\s+");
        if (tokens.length < 2) return; // need a command + a target

        String label = tokens[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) label = label.substring(colon + 1); // strip namespace, e.g. essentials:ban -> ban

        boolean playerBan = PLAYER_BAN_LABELS.contains(label);
        boolean ipBan = IP_BAN_LABELS.contains(label);
        if (!playerBan && !ipBan) return;

        String target = tokens[1];
        if (target.isBlank()) return;
        String detail = "via /" + label;

        if (playerBan) {
            boolean wasBanned = isNameBanned(target);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!wasBanned && isNameBanned(target)) {
                    announcePlayerBan(target, bannerName, detail);
                }
            }, CHECK_DELAY_TICKS);
        } else {
            // IP ban: the target may be a name or a literal IP, so detect via the IP ban list diff.
            Set<String> ipsBefore = bannedIps();
            // Snapshot who is online (and their IP) NOW, before the ban kicks them — so we can name them.
            Map<String, String> onlineIpByName = new HashMap<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                onlineIpByName.put(p.getName(), ipOf(p));
            }
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                Set<String> ipsNow = bannedIps();
                ipsNow.removeAll(ipsBefore); // newly banned IPs only
                if (ipsNow.isEmpty()) return;
                for (String ip : ipsNow) {
                    // Name any players who were online on this IP (they were struck by the ban).
                    List<String> struck = new ArrayList<>();
                    for (Map.Entry<String, String> e : onlineIpByName.entrySet()) {
                        if (ip.equals(e.getValue())) struck.add(e.getKey());
                    }
                    String label2 = struck.isEmpty() ? ("`" + ip + "`")
                            : (String.join(", ", struck) + " (`" + ip + "`)");
                    bridge.relayIpBanLog(label2, bannerName, detail);
                    for (String name : struck) announceHammer(name); // in-game flavor for kicked players
                }
            }, CHECK_DELAY_TICKS);
        }
    }

    // ------------------------------------------------------------------ announcing

    private void announcePlayerBan(String name, String bannerName, String detail) {
        announceHammer(name);
        bridge.relayPlayerBanLog(name, bannerName, detail);
    }

    /** The in-game part: broadcast the ban.hammer line + lightning sound to everyone, and relay to chat. */
    private void announceHammer(String name) {
        var cfg = plugin.getConfig();
        if (!cfg.getBoolean("ban-announce.enabled", true)) return;
        if (cfg.getBoolean("ban-announce.broadcast", true)) {
            Bukkit.getServer().broadcast(messages.get("ban.hammer", ph("player", name)));
        }
        if (cfg.getBoolean("ban-announce.play-sound", true)) {
            playThunder(cfg.getString("ban-announce.sound", "entity.lightning_bolt.thunder"));
        }
        if (cfg.getBoolean("ban-announce.to-discord-chat", true)) {
            bridge.relayBanAnnounce(name + " was struck by the ban hammer!");
        }
    }

    private void playThunder(String soundKey) {
        if (soundKey == null || soundKey.isBlank()) return;
        try {
            Sound sound = Sound.sound(Key.key(soundKey), Sound.Source.MASTER, 1f, 1f);
            for (Player p : Bukkit.getOnlinePlayers()) p.playSound(sound);
        } catch (Throwable ignored) {
            // an invalid sound key must never break the announcement
        }
    }

    // ------------------------------------------------------------------ ban-list helpers

    @SuppressWarnings("deprecation")
    private boolean isNameBanned(String name) {
        try {
            return Bukkit.getBanList(BanList.Type.NAME).isBanned(name);
        } catch (Throwable t) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private Set<String> bannedIps() {
        Set<String> ips = new HashSet<>();
        try {
            for (var entry : Bukkit.getBanList(BanList.Type.IP).getBanEntries()) {
                if (entry.getTarget() != null) ips.add(entry.getTarget());
            }
        } catch (Throwable ignored) {
        }
        return ips;
    }

    private static String ipOf(Player p) {
        return (p.getAddress() != null && p.getAddress().getAddress() != null)
                ? p.getAddress().getAddress().getHostAddress() : "";
    }
}
