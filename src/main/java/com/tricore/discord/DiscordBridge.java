package com.tricore.discord;

import com.tricore.config.Messages;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import com.tricore.util.Durations;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * DiscordSRV-style bridge between the Minecraft server and TriCore's own Discord bot.
 *
 * <p>It does four things:
 * <ul>
 *   <li><b>Chat relay</b> — mirrors in-game chat/join/leave/death to a chat channel <em>as embeds</em>
 *       (with the player's head), and relays messages typed in that channel back into the game using the
 *       Discord member's server nickname, role colour, and highest-role badge.</li>
 *   <li><b>Console feed</b> — installs a Log4j2 appender on the root logger and continuously batches
 *       server console output to a console channel.</li>
 *   <li><b>Remote commands</b> — allow-listed Discord users can run console commands by typing in the
 *       console channel or via the {@code /mc} slash command.</li>
 *   <li><b>Player list</b> — the {@code /players} slash command.</li>
 * </ul>
 *
 * <p><b>Threading.</b> The appender's {@code append()} and the flush task both run <em>off</em> the main
 * thread, touching only the queue and {@link DiscordBot} (thread-safe). Guild-message and slash-command
 * callbacks arrive on JDA threads; anything touching the Bukkit API is hopped onto the main thread via
 * {@link #runMain(Runnable)}. Every callback body is wrapped in {@code try/catch(Throwable)}.
 */
public final class DiscordBridge {

    // Default embed accent colours (per event type), as 0xRRGGBB. Overridable via discord.embed-colors.*.
    private static final int CHAT_COLOR = 0x5865F2;  // blurple
    private static final int JOIN_COLOR = 0x43B581;  // green
    private static final int QUIT_COLOR = 0x99AAB5;  // grey
    private static final int DEATH_COLOR = 0x992D22; // dark red
    private static final int STATUS_STOP_COLOR = 0xF04747; // red
    private static final int STATUS_WHITELIST_COLOR = 0xFFFFFF; // white (accent shown while whitelisted)
    private static final int SECURITY_COLOR = 0xFAA61A; // amber
    private static final int XRAY_COLOR = 0xE67E22; // orange
    private static final int WATCHDOG_COLOR = 0xFAA61A; // amber (anti-cheat flags)
    private static final int COMMAND_LOG_COLOR = 0x7289DA; // muted blurple

    /** Shared HTTP client for the optional chat webhook. */
    private static final java.net.http.HttpClient HTTP = java.net.http.HttpClient.newHttpClient();

    // Live colours (defaults above, overridden in reload from discord.embed-colors.*).
    private volatile int chatColor = CHAT_COLOR;
    private volatile int joinColor = JOIN_COLOR;
    private volatile int quitColor = QUIT_COLOR;
    private volatile int deathColor = DEATH_COLOR;
    private volatile int securityColor = SECURITY_COLOR;

    private final JavaPlugin plugin;
    private final Messages messages;

    /** Set via {@link #setBot(DiscordBot)}; read from JDA and async flush threads, hence volatile. */
    private volatile DiscordBot bot;

    // ---- config snapshot (refreshed by reload(); read from multiple threads) ----
    private volatile String chatChannelId = "";
    private volatile String consoleChannelId = "";
    private volatile boolean broadcastJoinLeave = true;
    /** Optional vanish source: vanished players are treated as offline in Discord lists/counts. */
    private volatile com.tricore.vanish.VanishManager vanish;
    private volatile boolean broadcastDeaths = true;
    private volatile int flushSeconds = 2;
    /** Discord user IDs allowed to run ANY server command (/mc + console channel). Immutable snapshot. */
    private volatile Set<String> consoleCommandUsers = Set.of();
    /** Discord role IDs whose members may use the moderation slash commands (NOT /mc). */
    private volatile Set<String> modRoleIds = Set.of();

    // ---- live server-status message (edited on join/leave until the server stops) ----
    private volatile String statusChannelId = "";
    private volatile String statusStarted = "Server is now online!";
    private volatile String statusStopped = "Server is shutting down.";
    private volatile String statusWhitelisted = "Server is whitelisted at this moment";

    /** Channel for high-severity security-audit events (blank = disabled). */
    private volatile String securityChannelId = "";
    /** Channel for staff notices (moderation actions, registrations/links). Blank = disabled. */
    private volatile String staffChannelId = "";
    /** Optional dedicated join/leave and death channels (blank = fall back to the chat channel). */
    private volatile String joinLeaveChannelId = "";
    private volatile String deathChannelId = "";
    /** Optional webhook: when set, relayed chat posts AS the player (name + skin head) instead of a bot embed. */
    private volatile String chatWebhookUrl = "";
    /** Staff command-log channel + the permissions that mark a player's commands as worth logging. */
    private volatile String commandLogChannelId = "";
    private volatile java.util.Set<String> commandLogPerms = java.util.Set.of();
    private volatile boolean commandLogAll = true; // log EVERY player's commands (else only watched-permission holders)
    /** EssentialsX/vanilla ban logs: player bans and IP bans go to separate channels (blank = that log off). */
    private volatile String playerBanChannelId = "";
    private volatile String ipBanChannelId = "";
    private static final int BAN_COLOR = 0xE74C3C; // red accent for ban log embeds
    /** Live faction-list message (edited in place, and re-adopted across restarts via history discovery). */
    private static final String FACTION_LIST_TITLE_PREFIX = "🏰 Factions";
    private volatile String factionListChannelId = "";
    private volatile String factionListMessageId;
    private enum FactionListState { UNKNOWN, RESOLVING, READY }
    private volatile FactionListState factionListState = FactionListState.UNKNOWN;
    private volatile java.util.List<FactionSummary> pendingFactionList = java.util.List.of();
    private final Object factionListLock = new Object();

    /** One faction row for the faction-list embed. {@code leaderDisplay} is already resolved (mention or name). */
    public record FactionSummary(String name, String tag, String leaderDisplay, int members) {}
    private volatile String statusMessageId; // id of the posted status message, once known
    private volatile boolean startAnnounced = false;

    // ---- console log feed (see the ConsoleAppender inner class) ----
    // Regex \x1B is the ANSI escape (ESC) byte; the rest strips the "[...m" SGR colour sequence.
    private static final java.util.regex.Pattern ANSI = java.util.regex.Pattern.compile("\\x1B\\[[;\\d]*m");
    // Large buffer + generous per-flush budget so the console channel mirrors output continuously and
    // rarely drops lines even under bursty logging (oldest lines are only dropped past MAX_LINES).
    private static final int MAX_LINES = 2000;
    private static final int MAX_MESSAGES_PER_FLUSH = 10;
    private final java.util.concurrent.ConcurrentLinkedQueue<String> queue = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private volatile org.apache.logging.log4j.core.Logger rootLogger;
    private ConsoleAppender appender;
    private org.bukkit.scheduler.BukkitTask flushTask;
    private int minLevelIntLevel; // set in reload from console-log-level; default INFO (400)

    public DiscordBridge(JavaPlugin plugin, Messages messages) {
        this.plugin = plugin;
        this.messages = messages;
        reload();
    }

    /** Injects the (already-constructed) bot. Call before {@link #start()}. */
    public void setBot(DiscordBot bot) {
        this.bot = bot;
    }

    /** Re-reads all {@code discord.*} bridge keys from the plugin config. Safe to call at any time. */
    public void reload() {
        var c = plugin.getConfig();
        chatChannelId = c.getString("discord.chat-channel-id", "");
        consoleChannelId = c.getString("discord.console-channel-id", "");
        broadcastJoinLeave = c.getBoolean("discord.broadcast-join-leave", true);
        broadcastDeaths = c.getBoolean("discord.broadcast-deaths", true);
        flushSeconds = Math.max(1, c.getInt("discord.console-flush-seconds", 2));

        String levelName = c.getString("discord.console-log-level", "INFO");
        org.apache.logging.log4j.Level level = org.apache.logging.log4j.Level.getLevel(
                levelName == null ? "INFO" : levelName.trim().toUpperCase(java.util.Locale.ROOT));
        minLevelIntLevel = (level != null ? level : org.apache.logging.log4j.Level.INFO).intLevel();

        consoleCommandUsers = Set.copyOf(c.getStringList("discord.console-command-users"));
        modRoleIds = Set.copyOf(c.getStringList("discord.mod-role-ids"));
        statusChannelId = c.getString("discord.status-channel-id", "");
        statusStarted = c.getString("discord.status-started", "Server is now online!");
        statusStopped = c.getString("discord.status-stopped", "Server is shutting down.");
        statusWhitelisted = c.getString("discord.status-whitelisted", "Server is whitelisted at this moment");
        securityChannelId = c.getString("discord.security-channel-id", "");
        staffChannelId = c.getString("discord.staff-channel-id", "");
        joinLeaveChannelId = c.getString("discord.join-leave-channel-id", "");
        deathChannelId = c.getString("discord.death-channel-id", "");
        chatWebhookUrl = c.getString("discord.chat-webhook-url", "");
        chatColor = colorFromConfig(c, "chat", CHAT_COLOR);
        joinColor = colorFromConfig(c, "join", JOIN_COLOR);
        quitColor = colorFromConfig(c, "quit", QUIT_COLOR);
        deathColor = colorFromConfig(c, "death", DEATH_COLOR);
        securityColor = colorFromConfig(c, "security", SECURITY_COLOR);
        commandLogChannelId = c.getString("discord.command-log-channel-id", "");
        commandLogPerms = java.util.Set.copyOf(c.getStringList("discord.command-log.watched-permissions"));
        commandLogAll = c.getBoolean("discord.command-log.all-players", true);
        playerBanChannelId = c.getString("discord.player-ban-channel-id", "");
        ipBanChannelId = c.getString("discord.ip-ban-channel-id", "");
        String newFactionListChannel = c.getString("discord.faction-list-channel-id", "");
        if (!java.util.Objects.equals(newFactionListChannel, factionListChannelId)) {
            // Channel changed (or first load): forget the old message and re-discover in the new channel.
            synchronized (factionListLock) {
                factionListChannelId = newFactionListChannel;
                factionListMessageId = null;
                factionListState = FactionListState.UNKNOWN;
            }
        }
    }

    /**
     * Edits (or first posts) the live faction-list embed in the faction-list channel. Each row shows the
     * faction, its tag, member count, and leader — as a Discord mention when linked, otherwise their name.
     * Safe to call from any thread.
     */
    public void updateFactionList(java.util.List<FactionSummary> factions) {
        DiscordBot b = bot;
        if (b == null || !b.isReady() || factionListChannelId == null || factionListChannelId.isBlank()) return;
        boolean resolveNow = false;
        synchronized (factionListLock) {
            pendingFactionList = factions != null ? factions : java.util.List.of();
            switch (factionListState) {
                case RESOLVING -> { return; }  // discovery in flight — its callback renders the latest snapshot
                case UNKNOWN -> { factionListState = FactionListState.RESOLVING; resolveNow = true; }
                case READY -> { }
            }
        }
        if (resolveNow) {
            // First push since (re)start: adopt our existing faction-list message so restarts EDIT it in
            // place (and delete any duplicates older versions left behind) instead of posting a new one.
            b.findOwnEmbedMessage(factionListChannelId, FACTION_LIST_TITLE_PREFIX, 50, id -> {
                synchronized (factionListLock) {
                    factionListMessageId = id;
                    factionListState = FactionListState.READY;
                }
                renderFactionList();
            });
        } else {
            renderFactionList();
        }
    }

    /** Posts (first time) or edits the faction-list embed from the latest snapshot. Safe from any thread. */
    private void renderFactionList() {
        DiscordBot b = bot;
        if (b == null || !b.isReady() || factionListChannelId == null || factionListChannelId.isBlank()) return;
        try {
            MessageEmbed built = buildFactionListEmbed(pendingFactionList);
            String id = factionListMessageId;
            if (id != null) {
                b.editEmbed(factionListChannelId, id, built);
            } else {
                b.sendEmbed(factionListChannelId, built,
                        newId -> { synchronized (factionListLock) { factionListMessageId = newId; } });
            }
        } catch (Throwable ignored) {
        }
    }

    private MessageEmbed buildFactionListEmbed(java.util.List<FactionSummary> factions) {
        EmbedBuilder embed = new EmbedBuilder()
                .setTitle(FACTION_LIST_TITLE_PREFIX + " (" + factions.size() + ")")
                .setColor(joinColor);
        if (factions.isEmpty()) {
            embed.setDescription("No factions yet.");
        } else {
            StringBuilder sb = new StringBuilder();
            for (FactionSummary f : factions) {
                sb.append("**[").append(f.tag()).append("] ").append(f.name()).append("**")
                        .append("  ·  ").append(f.members()).append(" member").append(f.members() == 1 ? "" : "s")
                        .append("  ·  led by ").append(f.leaderDisplay()).append('\n');
                if (sb.length() > 3800) { sb.append("…"); break; }
            }
            embed.setDescription(sb.toString());
        }
        return embed.build();
    }

    /** @return true if a player's commands should be logged (every player, or by any watched permission). */
    public boolean shouldLogCommandsOf(org.bukkit.entity.Player player) {
        if (commandLogChannelId == null || commandLogChannelId.isBlank()) return false;
        if (commandLogAll) return true; // log everyone
        for (String perm : commandLogPerms) {
            if (player.hasPermission(perm)) return true;
        }
        return false;
    }

    /** Posts a staff command to the command-log channel as an embed. */
    public void relayCommandLog(String playerName, String command) {
        DiscordBot b = bot;
        if (b == null || !b.isReady() || commandLogChannelId == null || commandLogChannelId.isBlank()) return;
        try {
            String cmd = command == null ? "" : command;
            if (cmd.length() > 1000) cmd = cmd.substring(0, 1000) + "…";
            bot.sendEmbed(commandLogChannelId, new EmbedBuilder()
                    .setAuthor(playerName, null, headUrl(playerName))
                    .setDescription("```" + cmd.replace("`", "'") + "```")
                    .setColor(COMMAND_LOG_COLOR)
                    .setFooter("command log")
                    .build());
        } catch (Throwable ignored) {
        }
    }

    /** Posts an X-ray alert to {@code channelId} as a nice embed with the miner's head. */
    public void relayXray(String channelId, String player, String block, int count, long seconds,
                          int x, int y, int z, String world) {
        DiscordBot b = bot;
        if (b == null || !b.isReady() || channelId == null || channelId.isBlank()) return;
        try {
            bot.sendEmbed(channelId, new EmbedBuilder()
                    .setAuthor("⛏ Possible X-ray — " + player, null, headUrl(player))
                    .addField("Block", "`" + block + "` ×" + count, true)
                    .addField("Window", seconds + "s", true)
                    .addField("Location", x + ", " + y + ", " + z + "  (" + world + ")", false)
                    .setColor(XRAY_COLOR)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    /** Posts a Watchdog anti-cheat flag (staff heads-up) to {@code channelId} as an amber embed. */
    public void relayWatchdogAlert(String channelId, String player, String check, int vl, String details) {
        DiscordBot b = bot;
        if (b == null || !b.isReady() || channelId == null || channelId.isBlank()) return;
        try {
            bot.sendEmbed(channelId, new EmbedBuilder()
                    .setAuthor("🐞 Watchdog flag — " + player, null, headUrl(player))
                    .addField("Check", check, true)
                    .addField("VL", Integer.toString(vl), true)
                    .addField("Detail", details == null || details.isBlank() ? "—" : details, false)
                    .setColor(WATCHDOG_COLOR)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    /** Posts a Watchdog removal (kick/ban) to {@code channelId} as a red embed. */
    public void relayWatchdogPunish(String channelId, String player, String action, String check, String details) {
        DiscordBot b = bot;
        if (b == null || !b.isReady() || channelId == null || channelId.isBlank()) return;
        try {
            String verb = "ban".equalsIgnoreCase(action) ? "banned" : "removed";
            bot.sendEmbed(channelId, new EmbedBuilder()
                    .setAuthor("⛔ Watchdog " + verb + " " + player, null, headUrl(player))
                    .addField("Check", check, true)
                    .addField("Action", action, true)
                    .addField("Detail", details == null || details.isBlank() ? "—" : details, false)
                    .setColor(BAN_COLOR)
                    .build());
        } catch (Throwable ignored) {
        }
    }


    /** Reads discord.embed-colors.&lt;key&gt; as a hex string ("#RRGGBB" or "RRGGBB"), or the fallback. */
    private static int colorFromConfig(org.bukkit.configuration.file.FileConfiguration c, String key, int fallback) {
        String hex = c.getString("discord.embed-colors." + key, "");
        if (hex == null || hex.isBlank()) return fallback;
        try {
            return Integer.parseInt(hex.trim().replace("#", ""), 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Posts a staff notice (moderation action / registration) to the staff channel, if configured. */
    public void relayStaff(String plainMessage) {
        DiscordBot b = bot;
        if (b == null || !b.isReady() || staffChannelId == null || staffChannelId.isBlank()
                || plainMessage == null || plainMessage.isBlank()) return;
        try {
            String desc = plainMessage.length() > 4000 ? plainMessage.substring(0, 4000) : plainMessage;
            bot.sendEmbed(staffChannelId, new EmbedBuilder().setDescription("🛡️ " + desc).setColor(securityColor).build());
        } catch (Throwable ignored) {
        }
    }

    /**
     * Mirrors a high-severity security-audit line to the configured security channel as an embed.
     * No-op if the bot isn't ready or no security channel is set. Thread-safe (called from the audit log,
     * which may run on any thread).
     */
    public void relaySecurity(String plainMessage) {
        DiscordBot b = bot;
        if (b == null || !b.isReady() || securityChannelId == null || securityChannelId.isBlank()
                || plainMessage == null || plainMessage.isBlank()) return;
        try {
            String desc = plainMessage.length() > 4000 ? plainMessage.substring(0, 4000) : plainMessage;
            bot.sendEmbed(securityChannelId, new EmbedBuilder()
                    .setDescription("🔐 " + desc)
                    .setColor(securityColor)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    /**
     * Installs the console-log appender on the root logger and starts the batched flush task.
     * A blank {@code console-channel-id} disables the whole console feature. Call after {@link #setBot}.
     */
    public void start() {
        if (consoleChannelId == null || consoleChannelId.isBlank()) return; // console feed off
        if (appender != null) return; // already started (guard against a double start on reload)
        rootLogger = (org.apache.logging.log4j.core.Logger) org.apache.logging.log4j.LogManager.getRootLogger();
        appender = new ConsoleAppender();
        appender.start();
        rootLogger.addAppender(appender);
        flushTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::flushConsole, 20L, Math.max(1, flushSeconds) * 20L);
    }

    /** Removes the appender and cancels the flush task. Safe to call even if {@link #start()} never ran. */
    public void shutdown() {
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
        if (appender != null && rootLogger != null) {
            rootLogger.removeAppender(appender);
        }
        if (appender != null) {
            appender.stop();
        }
        appender = null;
        rootLogger = null;
    }

    /** Drains batched log chunks to the console channel. Runs on the async flush thread. */
    private void flushConsole() {
        if (bot == null || !bot.isReady() || consoleChannelId == null || consoleChannelId.isBlank() || queue.isEmpty()) return;
        int sent = 0;
        StringBuilder chunk = new StringBuilder();
        String line;
        while (sent < MAX_MESSAGES_PER_FLUSH && (line = queue.poll()) != null) {
            if (line.length() > 1800) line = line.substring(0, 1800) + "…";
            if (chunk.length() + line.length() + 1 > 1800) {
                bot.sendToChannel(consoleChannelId, "```\n" + chunk + "```");
                chunk.setLength(0);
                sent++;
                if (sent >= MAX_MESSAGES_PER_FLUSH) break;
            }
            chunk.append(line).append('\n');
        }
        if (chunk.length() > 0 && sent < MAX_MESSAGES_PER_FLUSH) bot.sendToChannel(consoleChannelId, "```\n" + chunk + "```");
    }

    // ---------------------------------------------------------------------
    //  Discord -> server (guild messages + slash commands). On JDA threads.
    // ---------------------------------------------------------------------

    /**
     * Handles a message posted in a bridged guild channel. In the console channel it runs a command for
     * allow-listed users; in the chat channel it broadcasts the message in-game using the sender's
     * server nickname, highest-role badge, and role colour.
     *
     * @param displayName the member's server nickname (falls back to their username)
     * @param roleName    the member's highest role name, or null if they have none
     * @param roleColour  the member's role colour as 0xRRGGBB, or null if uncoloured
     */
    public void onGuildMessage(String channelId, String userId, String displayName, String roleName,
                               Integer roleColour, String content, Consumer<String> reply) {
        if (content == null || content.isBlank()) return;
        try {
            String console = consoleChannelId;
            String chat = chatChannelId;

            if (console != null && !console.isBlank() && console.equals(channelId)) {
                if (!consoleCommandUsers.contains(userId)) {
                    reply.accept("❌ You are not allowed to run commands.");
                    return;
                }
                String cmd = stripLeadingSlash(content);
                plugin.getLogger().info("[Discord] " + displayName + " ran: " + cmd);
                runMain(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd));
                reply.accept("✅ Ran `" + cmd + "` — output is in this channel.");
            } else if (chat != null && !chat.isBlank() && chat.equals(channelId)) {
                // Build coloured components so the in-game line copies the member's role colour + badge.
                // Message text is inserted unparsed, so Discord content can never inject MiniMessage.
                TextColor colour = roleColour != null ? TextColor.color(roleColour) : null;
                Component roleComp = (roleName != null && !roleName.isBlank())
                        ? Component.text("[" + roleName + "] ").color(colour != null ? colour : NamedTextColor.GRAY)
                        : Component.empty();
                Component nameComp = Component.text(displayName)
                        .color(colour != null ? colour : NamedTextColor.WHITE);
                runMain(() -> Bukkit.getServer().broadcast(messages.get("discord.chat-to-mc",
                        Placeholder.component("role", roleComp),
                        Placeholder.component("name", nameComp),
                        Messages.ph("message", content))));
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("[Discord] guild message handling failed: " + t);
        }
    }

    /** Handles a TriCore slash command ({@code /mc}, {@code /players}, and the moderation commands). */
    public void onSlashCommand(String name, String userId, String username, Set<String> roleIds,
                               Map<String, String> options, Consumer<String> reply) {
        try {
            switch (name) {
                case "mc" -> {
                    if (!consoleCommandUsers.contains(userId)) {
                        reply.accept("❌ You are not allowed to run commands.");
                        return;
                    }
                    String cmd = stripLeadingSlash(options.getOrDefault("command", "").strip());
                    if (cmd.isBlank()) {
                        reply.accept("Nothing to run.");
                        return;
                    }
                    plugin.getLogger().info("[Discord] " + username + " ran: " + cmd);
                    runMain(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd));
                    reply.accept("✅ Ran `" + cmd + "`.");
                }
                case "players" -> runMain(() -> {
                    var names = visiblePlayers().stream().map(Player::getName).toList();
                    if (names.isEmpty()) reply.accept("No players online.");
                    else reply.accept("Online (" + names.size() + "): " + String.join(", ", names));
                });
                case "seen" -> {
                    String player = opt(options, "player");
                    if (player.isBlank()) { reply.accept("Please specify a player."); return; }
                    runMain(() -> {
                        Player online = Bukkit.getPlayerExact(player);
                        if (online != null) { reply.accept("🟢 **" + online.getName() + "** is online now."); return; }
                        @SuppressWarnings("deprecation") OfflinePlayer off = Bukkit.getOfflinePlayer(player);
                        if (!off.hasPlayedBefore()) { reply.accept("❓ Never seen **" + player + "**."); return; }
                        long ago = System.currentTimeMillis() - off.getLastSeen();
                        String seenName = off.getName() != null ? off.getName() : player;
                        reply.accept("🕒 **" + seenName + "** was last seen " + Durations.format(ago) + " ago.");
                    });
                }
                case "playtime" -> {
                    String player = opt(options, "player");
                    if (player.isBlank()) { reply.accept("Please specify a player."); return; }
                    runMain(() -> {
                        Player online = Bukkit.getPlayerExact(player);
                        if (online == null) { reply.accept("⚠️ **" + player + "** must be online to read playtime."); return; }
                        long millis = online.getStatistic(Statistic.PLAY_ONE_MINUTE) * 50L;
                        reply.accept("⏱️ **" + online.getName() + "** has played for " + Durations.format(millis) + ".");
                    });
                }
                case "online" -> runMain(() -> {
                    var players = visiblePlayers();
                    double tps = Bukkit.getTPS()[0];
                    long uptimeMs = java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime();
                    String names = players.isEmpty() ? "—"
                            : players.stream().map(Player::getName).collect(java.util.stream.Collectors.joining(", "));
                    reply.accept("**Online: " + players.size() + " / " + Bukkit.getMaxPlayers() + "**"
                            + "\nTPS: " + String.format(java.util.Locale.ROOT, "%.1f", tps)
                            + "  |  Uptime: " + Durations.format(uptimeMs)
                            + "\n" + names);
                });
                case "say" -> {
                    if (notAllowedMod(userId, roleIds, reply)) return;
                    String message = opt(options, "message");
                    if (message.isBlank()) { reply.accept("Nothing to say."); return; }
                    runMain(() -> {
                        Bukkit.broadcast(net.kyori.adventure.text.Component.text("[Discord] " + username + ": " + message));
                        relayStaff(username + " used /say: " + message);
                        reply.accept("📢 Broadcast sent.");
                    });
                }
                case "whitelist" -> {
                    if (notAllowedMod(userId, roleIds, reply)) return;
                    String action = opt(options, "action").toLowerCase(java.util.Locale.ROOT);
                    String player = opt(options, "player");
                    runMain(() -> handleWhitelist(action, player, username, reply));
                }
                case "ban" -> {
                    if (notAllowedMod(userId, roleIds, reply)) return;
                    String player = opt(options, "player");
                    String reason = opt(options, "reason");
                    if (player.isBlank() || reason.isBlank()) { reply.accept("Player and reason are required."); return; }
                    plugin.getLogger().info("[Discord] " + username + " banned " + player + ": " + reason);
                    runMain(() -> {
                        banPlayer(player, reason, null);
                        relayStaff(username + " banned " + player + ": " + reason);
                        reply.accept("🔨 Banned **" + player + "** — " + reason);
                    });
                }
                case "kick" -> {
                    if (notAllowedMod(userId, roleIds, reply)) return;
                    String player = opt(options, "player");
                    String reason = opt(options, "reason");
                    if (player.isBlank() || reason.isBlank()) { reply.accept("Player and reason are required."); return; }
                    plugin.getLogger().info("[Discord] " + username + " kicked " + player + ": " + reason);
                    runMain(() -> {
                        Player target = Bukkit.getPlayerExact(player);
                        if (target == null) { reply.accept("⚠️ **" + player + "** is not online."); return; }
                        target.kick(net.kyori.adventure.text.Component.text("Kicked: " + reason));
                        relayStaff(username + " kicked " + player + ": " + reason);
                        reply.accept("👢 Kicked **" + player + "** — " + reason);
                    });
                }
                case "unban" -> {
                    if (notAllowedMod(userId, roleIds, reply)) return;
                    String player = opt(options, "player");
                    String reason = opt(options, "reason");
                    if (player.isBlank() || reason.isBlank()) { reply.accept("Player and reason are required."); return; }
                    plugin.getLogger().info("[Discord] " + username + " unbanned " + player + ": " + reason);
                    runMain(() -> {
                        unbanPlayer(player);
                        relayStaff(username + " unbanned " + player + ": " + reason);
                        reply.accept("✅ Unbanned **" + player + "** — " + reason);
                    });
                }
                case "tempban" -> {
                    if (notAllowedMod(userId, roleIds, reply)) return;
                    String player = opt(options, "player");
                    String reason = opt(options, "reason");
                    String duration = opt(options, "duration");
                    if (player.isBlank() || reason.isBlank()) { reply.accept("Player and reason are required."); return; }
                    long millis = com.tricore.util.Durations.parse(duration);
                    if (millis <= 0) { reply.accept("Invalid duration — try e.g. `2d`, `12h`, `30m`, `1w`."); return; }
                    plugin.getLogger().info("[Discord] " + username + " temp-banned " + player + " for " + duration + ": " + reason);
                    runMain(() -> {
                        banPlayer(player, reason, new java.util.Date(System.currentTimeMillis() + millis));
                        relayStaff(username + " temp-banned " + player + " (" + duration + "): " + reason);
                        reply.accept("⏳ Temp-banned **" + player + "** for `" + duration + "` — " + reason);
                    });
                }
                default -> reply.accept("Unknown command.");
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("[Discord] slash command handling failed: " + t);
        }
    }

    // ---------------------------------------------------------------------
    //  server -> Discord relays (called from BridgeListener). Sent as embeds.
    //  Each is a no-op unless the bot is ready and the chat channel is set.
    // ---------------------------------------------------------------------

    /**
     * Relays a player's chat line to the Discord chat channel as an embed with their head. {@code tag}
     * is the player's plain-text chat tag (e.g. {@code "[Owner] "}) and is shown before their name.
     */
    public void relayChat(String playerName, String tag, String plainMessage) {
        String msg = plainMessage == null ? "" : plainMessage;
        // Webhook mode: post AS the player (name + skin head), no bot embed. Independent of the bot.
        String url = chatWebhookUrl;
        if (url != null && !url.isBlank()) {
            String name = (tag == null || tag.isBlank() ? "" : tag) + playerName;
            postChatWebhook(url, name.length() > 80 ? name.substring(0, 80) : name, headUrl(playerName), msg);
            return;
        }
        if (!chatReady()) return;
        try {
            String author = (tag == null || tag.isBlank() ? "" : tag) + playerName;
            if (author.length() > 256) author = author.substring(0, 256); // embed author-name cap
            MessageEmbed embed = new EmbedBuilder()
                    .setAuthor(author, null, headUrl(playerName))
                    .setDescription(msg.isBlank() ? "​" : msg)
                    .setColor(chatColor)
                    .build();
            bot.sendEmbed(chatChannelId, embed);
        } catch (Throwable ignored) {
        }
    }

    /** Relays a join as a green embed to the join/leave channel (or chat channel), if enabled. */
    public void relayJoin(String playerName) {
        if (!broadcastJoinLeave || !botReady()) return;
        String ch = route(joinLeaveChannelId);
        if (ch == null || ch.isBlank()) return;
        try {
            bot.sendEmbed(ch, new EmbedBuilder()
                    .setAuthor(playerName + " joined the server", null, headUrl(playerName))
                    .setColor(joinColor)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    /** Relays a quit as a grey embed to the join/leave channel (or chat channel), if enabled. */
    public void relayQuit(String playerName) {
        if (!broadcastJoinLeave || !botReady()) return;
        String ch = route(joinLeaveChannelId);
        if (ch == null || ch.isBlank()) return;
        try {
            bot.sendEmbed(ch, new EmbedBuilder()
                    .setAuthor(playerName + " left the server", null, headUrl(playerName))
                    .setColor(quitColor)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    /** Relays a death message as a dark-red embed to the death channel (or chat channel), if enabled. */
    public void relayDeath(String plainDeathMessage) {
        if (!broadcastDeaths || plainDeathMessage == null || plainDeathMessage.isBlank() || !botReady()) return;
        String ch = route(deathChannelId);
        if (ch == null || ch.isBlank()) return;
        try {
            bot.sendEmbed(ch, new EmbedBuilder()
                    .setDescription("💀  " + plainDeathMessage) // 💀
                    .setColor(deathColor)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    /** @return {@code specific} if set, otherwise the main chat channel (may be blank). */
    private String route(String specific) {
        return (specific != null && !specific.isBlank()) ? specific : chatChannelId;
    }

    /** Relays a server broadcast (/bc, /broadcast) into the chat-link channel as a system line. */
    public void relayBroadcast(String plainMessage) {
        if (plainMessage == null || plainMessage.isBlank() || !botReady()
                || chatChannelId == null || chatChannelId.isBlank()) return;
        try {
            String desc = plainMessage.length() > 4000 ? plainMessage.substring(0, 4000) : plainMessage;
            bot.sendEmbed(chatChannelId, new EmbedBuilder()
                    .setDescription("📢  " + desc)
                    .setColor(chatColor)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    /** Announces a ban into the chat-link channel as a system line (no player-as-author). */
    public void relayBanAnnounce(String plainSentence) {
        if (plainSentence == null || plainSentence.isBlank() || !botReady()
                || chatChannelId == null || chatChannelId.isBlank()) return;
        try {
            bot.sendEmbed(chatChannelId, new EmbedBuilder()
                    .setDescription("🔨  " + plainSentence)
                    .setColor(BAN_COLOR)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    /** Logs a player ban (EssentialsX/vanilla /ban, /tempban) to the player-ban log channel. */
    public void relayPlayerBanLog(String bannedName, String bannerName, String detail) {
        if (!botReady() || playerBanChannelId == null || playerBanChannelId.isBlank()) return;
        try {
            EmbedBuilder e = new EmbedBuilder()
                    .setAuthor("⛔  " + bannedName + " was banned", null, headUrl(bannedName))
                    .setColor(BAN_COLOR)
                    .addField("Banned by", blankTo(bannerName, "Console"), true);
            if (detail != null && !detail.isBlank()) e.addField("Details", detail, true);
            bot.sendEmbed(playerBanChannelId, e.build());
        } catch (Throwable ignored) {
        }
    }

    /** Logs an IP ban (EssentialsX/vanilla /banip, /ban-ip) to the IP-ban log channel. */
    public void relayIpBanLog(String targetLabel, String bannerName, String detail) {
        if (!botReady() || ipBanChannelId == null || ipBanChannelId.isBlank()) return;
        try {
            EmbedBuilder e = new EmbedBuilder()
                    .setAuthor("🚫  IP banned: " + targetLabel)
                    .setColor(BAN_COLOR)
                    .addField("Banned by", blankTo(bannerName, "Console"), true);
            if (detail != null && !detail.isBlank()) e.addField("Details", detail, true);
            bot.sendEmbed(ipBanChannelId, e.build());
        } catch (Throwable ignored) {
        }
    }

    private static String blankTo(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s;
    }

    private boolean botReady() {
        DiscordBot b = bot;
        return b != null && b.isReady();
    }

    /** Fire-and-forget webhook POST so relayed chat appears as the player. JSON is hand-built + escaped. */
    private void postChatWebhook(String url, String username, String avatarUrl, String content) {
        if (content.length() > 1900) content = content.substring(0, 1900);
        String body = "{\"username\":\"" + jsonEscape(username) + "\",\"avatar_url\":\"" + jsonEscape(avatarUrl)
                + "\",\"content\":\"" + jsonEscape(content)
                + "\",\"allowed_mentions\":{\"parse\":[]}}"; // never ping anyone
        try {
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(url))
                    .header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body, java.nio.charset.StandardCharsets.UTF_8))
                    .build();
            HTTP.sendAsync(req, java.net.http.HttpResponse.BodyHandlers.discarding())
                    .exceptionally(t -> null); // swallow — a webhook failure must never affect gameplay
        } catch (Throwable ignored) {
        }
    }

    private static String jsonEscape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------------
    //  server status message (live player count)
    // ---------------------------------------------------------------------

    /** Posts the one-shot "server online" status message (with player count) once the bot is ready. */
    public void announceServerStart() {
        if (startAnnounced) return;
        DiscordBot b = bot;
        if (b == null || !b.isReady() || statusChannelId == null || statusChannelId.isBlank()) return;
        startAnnounced = true;
        runMain(() -> b.sendEmbed(statusChannelId,
                onlineEmbed(visibleCount(), Bukkit.getMaxPlayers()),
                id -> statusMessageId = id));
    }

    /** Re-edits the status message with the current player count. Called on join/quit. */
    public void refreshStatus() {
        DiscordBot b = bot;
        if (b == null || !b.isReady() || statusChannelId == null || statusChannelId.isBlank() || statusMessageId == null) return;
        // Runs next tick, so the just-joined/left player is reflected accurately in getOnlinePlayers().
        runMain(() -> b.editEmbed(statusChannelId, statusMessageId,
                onlineEmbed(visibleCount(), Bukkit.getMaxPlayers())));
    }

    /** Best-effort "server stopping" update, sent (blocking) before the bot shuts down. */
    public void announceServerStop() {
        DiscordBot b = bot;
        if (b == null || !b.isReady() || statusChannelId == null || statusChannelId.isBlank()) return;
        MessageEmbed embed = new EmbedBuilder()
                .setTitle("🔴 " + statusStopped)
                .setColor(STATUS_STOP_COLOR)
                .build();
        if (statusMessageId != null) b.editEmbedBlocking(statusChannelId, statusMessageId, embed);
        else b.sendEmbedBlocking(statusChannelId, embed);
    }

    public void setVanishManager(com.tricore.vanish.VanishManager vanish) {
        this.vanish = vanish;
    }

    /** Online players that a vanished staff member should NOT appear among (vanished = treated as offline). */
    private java.util.List<Player> visiblePlayers() {
        com.tricore.vanish.VanishManager v = vanish;
        return Bukkit.getOnlinePlayers().stream()
                .filter(p -> v == null || !v.isVanished(p))
                .map(p -> (Player) p)
                .toList();
    }

    private int visibleCount() {
        return visiblePlayers().size();
    }

    /**
     * Mirrors a vanish toggle to Discord: a staff member who vanishes "leaves" the server (and rejoining on
     * unvanish). Called on the main thread from {@link com.tricore.vanish.VanishManager}.
     */
    public void onVanish(String playerName, boolean vanished) {
        if (vanished) relayQuit(playerName);
        else relayJoin(playerName);
        refreshStatus();
    }

    private MessageEmbed onlineEmbed(int count, int max) {
        // While the whitelist is on, show a white ⚪ + white accent "whitelisted" notice instead of the
        // green "online" state (still with the live player count). Called on the main thread, so
        // Bukkit.hasWhitelist() is safe to read here.
        boolean whitelisted = Bukkit.hasWhitelist();
        return new EmbedBuilder()
                .setTitle(whitelisted ? "⚪ " + statusWhitelisted : "🟢 " + statusStarted)
                .addField("Players online", count + " / " + max, false)
                .setColor(whitelisted ? STATUS_WHITELIST_COLOR : JOIN_COLOR)
                .build();
    }

    // ---------------------------------------------------------------------
    //  helpers
    // ---------------------------------------------------------------------

    private boolean chatReady() {
        DiscordBot b = bot;
        return b != null && b.isReady() && chatChannelId != null && !chatChannelId.isBlank();
    }

    /** A player-head avatar URL for embed author icons (falls back to a default head for offline names). */
    private static String headUrl(String name) {
        return "https://mc-heads.net/avatar/" + name.replace(" ", "%20") + "/64";
    }

    /** Runs {@code r} on the main thread, guarding against exceptions so a bad command can't crash a tick. */
    private void runMain(Runnable r) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                r.run();
            } catch (Throwable t) {
                plugin.getLogger().warning("[Discord] main-thread task failed: " + t);
            }
        });
    }

    /** Strips a single optional leading slash — Discord users may or may not prefix commands with "/". */
    private static String stripLeadingSlash(String s) {
        return s.startsWith("/") ? s.substring(1) : s;
    }

    /**
     * @return true (after replying) unless the user may use the moderation commands — i.e. they are on
     *         the {@code console-command-users} allowlist OR hold one of the configured {@code mod-role-ids}.
     *         ({@code /mc} and the console channel do NOT use this — they require the allowlist only.)
     */
    private boolean notAllowedMod(String userId, Set<String> roleIds, Consumer<String> reply) {
        if (consoleCommandUsers.contains(userId)) return false;
        for (String roleId : roleIds) {
            if (modRoleIds.contains(roleId)) return false;
        }
        reply.accept("❌ You are not allowed to do that.");
        return true;
    }

    private static String opt(Map<String, String> options, String key) {
        return options.getOrDefault(key, "").strip();
    }

    /** Handles {@code /whitelist add|remove|list}. Runs on the main thread. */
    @SuppressWarnings("deprecation") // getOfflinePlayer(String) is the intended offline lookup here
    private void handleWhitelist(String action, String player, String username, Consumer<String> reply) {
        switch (action) {
            case "add" -> {
                if (player.isBlank()) { reply.accept("Player name required."); return; }
                Bukkit.getOfflinePlayer(player).setWhitelisted(true);
                relayStaff(username + " whitelisted " + player);
                reply.accept("✅ Whitelisted **" + player + "**.");
            }
            case "remove" -> {
                if (player.isBlank()) { reply.accept("Player name required."); return; }
                Bukkit.getOfflinePlayer(player).setWhitelisted(false);
                relayStaff(username + " removed " + player + " from the whitelist");
                reply.accept("✅ Removed **" + player + "** from the whitelist.");
            }
            case "list" -> {
                var names = Bukkit.getWhitelistedPlayers().stream()
                        .map(org.bukkit.OfflinePlayer::getName).filter(java.util.Objects::nonNull).toList();
                reply.accept(names.isEmpty() ? "Whitelist is empty."
                        : "Whitelist (" + names.size() + "): " + String.join(", ", names));
            }
            default -> reply.accept("Usage: /whitelist <add|remove|list> [player]");
        }
    }

    /** Adds a (permanent if {@code expires} is null, otherwise temporary) ban and kicks the target if online. */
    @SuppressWarnings({"deprecation", "unchecked"})
    private void banPlayer(String name, String reason, java.util.Date expires) {
        Bukkit.getBanList(org.bukkit.BanList.Type.NAME).addBan(name, reason, expires, "Discord");
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            online.kick(net.kyori.adventure.text.Component.text(
                    (expires == null ? "Banned: " : "Temp-banned: ") + reason));
        }
    }

    @SuppressWarnings({"deprecation", "unchecked"})
    private void unbanPlayer(String name) {
        Bukkit.getBanList(org.bukkit.BanList.Type.NAME).pardon(name);
    }

    /**
     * Log4j2 appender that captures root-logger events (off the main thread) and buffers them for the
     * batched {@link #flushConsole()} task. It filters by level, drops JDA's own logging to avoid a
     * feedback loop, strips ANSI colour codes, and caps the buffer at {@link #MAX_LINES}.
     */
    private final class ConsoleAppender extends org.apache.logging.log4j.core.appender.AbstractAppender {
        ConsoleAppender() { super("TriCoreConsole", null, null, true, org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY); }
        @Override public void append(org.apache.logging.log4j.core.LogEvent event) {
            try {
                if (event.getLevel().intLevel() > minLevelIntLevel) return; // lower intLevel = more severe
                String logger = event.getLoggerName() == null ? "" : event.getLoggerName();
                if (logger.startsWith("net.dv8tion") || logger.contains("JDA")) return; // avoid feedback loop
                String msg = ANSI.matcher(event.getMessage().getFormattedMessage()).replaceAll("");
                if (msg.isBlank()) return;
                queue.offer("[" + event.getLevel().name() + "] " + msg);
                while (queue.size() > MAX_LINES) queue.poll();
            } catch (Throwable ignored) {}
        }
    }
}
