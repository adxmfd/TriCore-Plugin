package com.tricore.xray;

import com.tricore.config.Messages;
import com.tricore.discord.DiscordBridge;
import com.tricore.util.BreakGuard;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.tricore.config.Messages.ph;

/**
 * Watches for players mining configured valuable blocks and alerts staff — the classic "is this player
 * X-raying?" tripwire.
 *
 * <p>Detection is <b>rate based</b>: each watched block has an {@code alert-every} threshold and a
 * {@code time-limit-seconds} window, and staff are alerted when a player breaks that many of the
 * material within that window (then the window resets for them). A legitimate player who slowly finds a
 * vein stays under the rate; a grinder tearing through ore trips it. A window of {@code 0} disables the
 * time limit and simply alerts on every Nth break (cumulative).
 *
 * <p>The config snapshot is published through {@code volatile} fields so a {@code /tricore reload} is
 * visible immediately. Everything runs on the main thread (block-break/quit events), where
 * {@link Messages#send} and {@link DiscordBot#sendToChannel} are safe.
 */
public final class XrayManager {

    private static final String BYPASS_PERMISSION = "tricore.xray.bypass";
    private static final String ALERT_PERMISSION = "tricore.xray.alert";

    /** A watched block's alert rule: alert after {@code threshold} breaks within {@code windowMillis}. */
    private record Rule(int threshold, long windowMillis) {}

    private final JavaPlugin plugin;
    private final Messages messages;
    private final DiscordBridge discord; // never null; the bridge no-ops if the bot is unavailable
    private final BreakGuard breakGuard; // true while VeinMiner is breaking blocks — ignore those

    /** uuid -> (material -> recent break timestamps). Outer map concurrent as a defensive measure. */
    private final Map<UUID, Map<Material, Deque<Long>>> breaks = new ConcurrentHashMap<>();

    // --- Config snapshot; volatile so a main-thread reload() publishes to any reader immediately. ---
    private volatile boolean enabled;
    private volatile Map<Material, Rule> watched = Map.of();
    private volatile String discordChannelId = "";

    public XrayManager(JavaPlugin plugin, Messages messages, DiscordBridge discord, BreakGuard breakGuard) {
        this.plugin = plugin;
        this.messages = messages;
        this.discord = discord;
        this.breakGuard = breakGuard;
        reload();
    }

    /** Re-reads the X-ray section from {@code config.yml} on a {@code /tricore reload}. */
    public void reload() {
        this.enabled = plugin.getConfig().getBoolean("xray.enabled", true);
        this.discordChannelId = plugin.getConfig().getString("xray.discord-channel-id", "");
        long defaultWindow = Math.max(0, plugin.getConfig().getInt("xray.time-limit-seconds", 300)) * 1000L;

        Map<Material, Rule> rebuilt = new EnumMap<>(Material.class);
        ConfigurationSection blocks = plugin.getConfig().getConfigurationSection("xray.blocks");
        if (blocks != null) {
            for (String id : blocks.getKeys(false)) {
                Material material = Material.matchMaterial(id);
                if (material == null) {
                    plugin.getLogger().warning("Unknown xray.blocks material '" + id + "' — skipping.");
                    continue;
                }
                int threshold = Math.max(1, blocks.getInt(id + ".alert-every", 1));
                // Per-block window overrides the global default; -1 means "use the global default".
                int blockWindowSec = blocks.getInt(id + ".time-limit-seconds", -1);
                long windowMillis = blockWindowSec >= 0 ? blockWindowSec * 1000L : defaultWindow;
                rebuilt.put(material, new Rule(threshold, windowMillis));
            }
        }
        this.watched = rebuilt.isEmpty() ? Map.of() : Map.copyOf(rebuilt);
    }

    /**
     * Records a block break and, when a player breaks a watched material {@code threshold} times within
     * its window, alerts staff in-game and (if configured) in Discord. No-op when disabled, the block is
     * not watched, or the miner holds {@link #BYPASS_PERMISSION}.
     */
    public void handleBreak(Player player, Block block) {
        if (!enabled) return;
        if (breakGuard.active()) return; // synthetic VeinMiner breaks aren't real mining
        if (player.hasPermission(BYPASS_PERMISSION)) return; // trusted staff never trip the alert

        Material type = block.getType();
        Rule rule = watched.get(type);
        if (rule == null) return;

        Deque<Long> times = breaks
                .computeIfAbsent(player.getUniqueId(), k -> new EnumMap<>(Material.class))
                .computeIfAbsent(type, k -> new ArrayDeque<>());

        long now = System.currentTimeMillis();
        if (rule.windowMillis() > 0) {
            // Drop breaks that fell outside the sliding window.
            while (!times.isEmpty() && now - times.peekFirst() > rule.windowMillis()) times.pollFirst();
        }
        times.addLast(now);
        if (times.size() < rule.threshold()) return;

        int count = times.size();
        times.clear(); // reset so the next alert needs a fresh burst

        String blockName = type.name().toLowerCase(Locale.ROOT);
        int x = block.getX(), y = block.getY(), z = block.getZ();
        String world = block.getWorld().getName();
        String seconds = Long.toString(rule.windowMillis() / 1000L);

        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (!staff.hasPermission(ALERT_PERMISSION)) continue;
            messages.send(staff, "xray.alert",
                    ph("player", player.getName()),
                    ph("block", blockName),
                    ph("count", Integer.toString(count)),
                    ph("seconds", seconds),
                    ph("x", Integer.toString(x)),
                    ph("y", Integer.toString(y)),
                    ph("z", Integer.toString(z)),
                    ph("world", world));
        }

        if (discordChannelId != null && !discordChannelId.isBlank()) {
            discord.relayXray(discordChannelId, player.getName(), blockName, count,
                    rule.windowMillis() / 1000L, x, y, z, world);
        }
    }

    /** Drops a player's tracked breaks. Call this on quit. */
    public void unloadPlayer(UUID uuid) {
        breaks.remove(uuid);
    }
}
