package com.tricore.discord;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.ChannelType;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.requests.GatewayIntent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Thin wrapper around a self-hosted JDA gateway connection. TriCore runs its <em>own</em> Discord bot
 * (not DiscordSRV); the token comes from a {@code .env} file. It bridges JDA to three handlers —
 * direct messages (account linking), guild channel messages (chat bridge + console channel), and
 * slash commands (moderator commands) — and can push messages to a channel by ID.
 *
 * <p>Reading message text requires the privileged <strong>MESSAGE CONTENT</strong> intent, and slash
 * commands require the bot to be invited with the {@code applications.commands} scope. Every callback
 * fires on a JDA thread; the handlers are responsible for hopping to the Bukkit main thread.
 */
public final class DiscordBot {

    private final JavaPlugin plugin;
    private final String token;
    private final String activity;
    private final boolean guildMembers; // enable the privileged GUILD_MEMBERS intent + member cache (role sync)
    private final DiscordDmHandler dmHandler;
    private final GuildMessageHandler guildHandler;
    private final SlashCommandHandler slashHandler;

    private volatile JDA jda;
    private volatile boolean ready;
    private volatile Runnable readyCallback; // invoked once the gateway is READY (server-start announce)
    /** Optional extra JDA listener (the interactive /faction controller). Added at build time. */
    private volatile Object extraListener;
    /** Called (on a JDA thread) when a member's roles change: (discordUserId, currentRoleIds). */
    private volatile java.util.function.BiConsumer<String, java.util.Set<String>> roleUpdateHandler;

    public DiscordBot(JavaPlugin plugin, String token, String activity, boolean guildMembers,
                      DiscordDmHandler dmHandler, GuildMessageHandler guildHandler, SlashCommandHandler slashHandler) {
        this.plugin = plugin;
        this.token = token;
        this.activity = activity;
        this.guildMembers = guildMembers;
        this.dmHandler = dmHandler;
        this.guildHandler = guildHandler;
        this.slashHandler = slashHandler;
    }

    /** Sets the member-role-change callback (for LuckPerms role sync). */
    public void setRoleUpdateHandler(java.util.function.BiConsumer<String, java.util.Set<String>> handler) {
        this.roleUpdateHandler = handler;
    }

    /** Registers an extra JDA listener (e.g. the /faction interaction controller). Call before {@link #start()}. */
    public void setExtraListener(Object listener) {
        this.extraListener = listener;
    }

    /**
     * @return the cached role IDs of {@code userId} across the bot's guilds (union), or an empty set if
     *         the member isn't cached. Requires the GUILD_MEMBERS intent (guildMembers=true).
     */
    public java.util.Set<String> cachedMemberRoleIds(String userId) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        if (jda == null || userId == null) return ids;
        try {
            for (Guild guild : jda.getGuilds()) {
                Member m = guild.getMemberById(userId);
                if (m != null) {
                    for (Role r : m.getRoles()) ids.add(r.getId());
                }
            }
        } catch (Throwable ignored) {
        }
        return ids;
    }

    /**
     * Begins connecting to the Discord gateway. Non-blocking, safe to call from the main thread.
     *
     * @return true if the bot began connecting, false if the token was blank or JDA failed to build
     */
    public boolean start() {
        if (token == null || token.isBlank()) {
            plugin.getLogger().warning("No Discord bot token set (.env DISCORD_BOT_TOKEN) — Discord features disabled.");
            return false;
        }
        try {
            EnumSet<GatewayIntent> intents = EnumSet.of(
                    GatewayIntent.DIRECT_MESSAGES,
                    GatewayIntent.GUILD_MESSAGES,
                    GatewayIntent.MESSAGE_CONTENT);
            if (guildMembers) intents.add(GatewayIntent.GUILD_MEMBERS); // privileged; needed for role sync
            JDABuilder builder = JDABuilder.createLight(token, intents).addEventListeners(new BotListener());
            if (extraListener != null) builder.addEventListeners(extraListener); // interactive /faction controller
            if (guildMembers) {
                builder.setChunkingFilter(net.dv8tion.jda.api.utils.ChunkingFilter.ALL)
                        .setMemberCachePolicy(net.dv8tion.jda.api.utils.MemberCachePolicy.ALL);
            }
            jda = builder.build(); // non-blocking; do NOT awaitReady() — it would block the caller (main) thread
            return true;
        } catch (Throwable t) {
            // Throwable, not Exception: a missing JDA/transitive class surfaces as an Error. Swallow it
            // so a Discord problem never propagates out and disables the plugin.
            plugin.getLogger().warning("Failed to start Discord bot: " + t);
            return false;
        }
    }

    public boolean isReady() {
        return jda != null && ready;
    }

    public String botName() {
        return (jda != null && jda.getSelfUser() != null) ? jda.getSelfUser().getName() : "the bot";
    }

    /** Opens a DM with a user by ID and sends them a message. No-op if not ready. Best-effort/async. */
    public void dmUser(String userId, String message) {
        if (!isReady() || userId == null || userId.isBlank() || message == null || message.isEmpty()) return;
        try {
            jda.retrieveUserById(userId).queue(
                    user -> user.openPrivateChannel().queue(
                            channel -> channel.sendMessage(message).queue(null, err -> {}),
                            err -> {}),
                    err -> {});
        } catch (Throwable ignored) {
            // user gone / DMs closed / rate limited — never propagate
        }
    }

    /** Sends a plain message to a channel by ID. No-op if not ready / channel missing. Mentions are disabled. */
    public void sendToChannel(String channelId, String message) {
        if (!isReady() || channelId == null || channelId.isBlank() || message == null || message.isEmpty()) return;
        try {
            MessageChannel channel = jda.getChannelById(MessageChannel.class, channelId);
            if (channel == null) return;
            channel.sendMessage(message)
                    .setAllowedMentions(Collections.emptyList()) // never let relayed text ping @everyone/roles
                    .queue(null, err -> {});
        } catch (Throwable ignored) {
            // channel gone / no perms / rate limited — never let logging or relaying crash the caller
        }
    }

    /** Sends an embed to a channel by ID. No-op if not ready / channel missing. Mentions are disabled. */
    public void sendEmbed(String channelId, MessageEmbed embed) {
        sendEmbed(channelId, embed, null);
    }

    /** Sends an embed and, on success, reports the created message's ID to {@code onSent} (for later edits). */
    public void sendEmbed(String channelId, MessageEmbed embed, Consumer<String> onSent) {
        if (!isReady() || channelId == null || channelId.isBlank() || embed == null) return;
        try {
            MessageChannel channel = jda.getChannelById(MessageChannel.class, channelId);
            if (channel == null) return;
            channel.sendMessageEmbeds(embed)
                    .setAllowedMentions(Collections.emptyList())
                    .queue(m -> { if (onSent != null) onSent.accept(m.getId()); }, err -> {});
        } catch (Throwable ignored) {
        }
    }

    /** Edits a previously-sent embed message in place. No-op if not ready / message gone. */
    public void editEmbed(String channelId, String messageId, MessageEmbed embed) {
        if (!isReady() || channelId == null || channelId.isBlank() || messageId == null || embed == null) return;
        try {
            MessageChannel channel = jda.getChannelById(MessageChannel.class, channelId);
            if (channel == null) return;
            channel.editMessageEmbedsById(messageId, embed).queue(null, err -> {});
        } catch (Throwable ignored) {
        }
    }

    /**
     * Finds a message the bot itself previously posted in {@code channelId} whose first embed title starts
     * with {@code titlePrefix} — so a "live" embed (e.g. the faction list) can be edited in place across
     * restarts instead of posting a fresh copy each boot. Reports the NEWEST match's id (or {@code null} if
     * none) to {@code onFound}, and best-effort deletes any older duplicate matches left by previous runs.
     * Runs on a JDA thread; needs the Read Message History permission in the channel.
     */
    public void findOwnEmbedMessage(String channelId, String titlePrefix, int lookback, Consumer<String> onFound) {
        Consumer<String> cb = onFound != null ? onFound : id -> {};
        if (!isReady() || channelId == null || channelId.isBlank() || titlePrefix == null) { cb.accept(null); return; }
        try {
            MessageChannel channel = jda.getChannelById(MessageChannel.class, channelId);
            if (channel == null) { cb.accept(null); return; }
            String selfId = jda.getSelfUser().getId();
            int limit = Math.max(1, Math.min(100, lookback));
            channel.getHistory().retrievePast(limit).queue(messages -> {
                String newest = null;                                  // retrievePast returns newest-first
                java.util.List<String> duplicates = new java.util.ArrayList<>();
                for (net.dv8tion.jda.api.entities.Message m : messages) {
                    if (m.getAuthor() == null || !selfId.equals(m.getAuthor().getId())) continue;
                    if (m.getEmbeds().isEmpty()) continue;
                    String title = m.getEmbeds().get(0).getTitle();
                    if (title == null || !title.startsWith(titlePrefix)) continue;
                    if (newest == null) newest = m.getId();
                    else duplicates.add(m.getId());                    // copies from earlier restarts
                }
                for (String dup : duplicates) {
                    try { channel.deleteMessageById(dup).queue(null, err -> {}); } catch (Throwable ignored) {}
                }
                cb.accept(newest);
            }, err -> cb.accept(null));
        } catch (Throwable t) {
            cb.accept(null);
        }
    }

    /** Blocking embed send — used during shutdown, when a queued send would not flush before JDA stops. */
    public void sendEmbedBlocking(String channelId, MessageEmbed embed) {
        if (!isReady() || channelId == null || channelId.isBlank() || embed == null) return;
        try {
            MessageChannel channel = jda.getChannelById(MessageChannel.class, channelId);
            if (channel == null) return;
            channel.sendMessageEmbeds(embed).setAllowedMentions(Collections.emptyList()).complete();
        } catch (Throwable ignored) {
        }
    }

    /** Blocking embed edit — used during shutdown. */
    public void editEmbedBlocking(String channelId, String messageId, MessageEmbed embed) {
        if (!isReady() || channelId == null || channelId.isBlank() || messageId == null || embed == null) return;
        try {
            MessageChannel channel = jda.getChannelById(MessageChannel.class, channelId);
            if (channel == null) return;
            channel.editMessageEmbedsById(messageId, embed).complete();
        } catch (Throwable ignored) {
        }
    }

    /** Sets a callback run once the gateway reaches READY (used for the server-start announcement). */
    public void setReadyCallback(Runnable readyCallback) {
        this.readyCallback = readyCallback;
    }

    public void shutdown() {
        if (jda != null) jda.shutdownNow();
    }

    private final class BotListener extends ListenerAdapter {

        @Override
        public void onReady(ReadyEvent event) {
            ready = true;
            if (activity != null && !activity.isBlank()) {
                jda.getPresence().setActivity(Activity.playing(activity));
            }
            // Register moderator slash commands per-guild (instant, unlike global commands).
            for (Guild guild : jda.getGuilds()) {
                guild.updateCommands().addCommands(
                        Commands.slash("mc", "Run a server command as console")
                                .addOption(OptionType.STRING, "command", "The command to run", true),
                        Commands.slash("players", "List online players"),
                        Commands.slash("seen", "When a Minecraft player was last online")
                                .addOption(OptionType.STRING, "player", "Minecraft username", true),
                        Commands.slash("playtime", "A player's total playtime (online players only)")
                                .addOption(OptionType.STRING, "player", "Minecraft username", true),
                        Commands.slash("online", "Online players, TPS and uptime"),
                        Commands.slash("say", "Broadcast a message in-game")
                                .addOption(OptionType.STRING, "message", "The message to broadcast", true),
                        Commands.slash("whitelist", "Manage the server whitelist")
                                .addOption(OptionType.STRING, "action", "add, remove, or list", true)
                                .addOption(OptionType.STRING, "player", "Minecraft username (for add/remove)", false),
                        Commands.slash("ban", "Ban a player")
                                .addOption(OptionType.STRING, "player", "Minecraft username", true)
                                .addOption(OptionType.STRING, "reason", "Reason for the ban", true),
                        Commands.slash("kick", "Kick an online player")
                                .addOption(OptionType.STRING, "player", "Minecraft username", true)
                                .addOption(OptionType.STRING, "reason", "Reason for the kick", true),
                        Commands.slash("unban", "Unban a player")
                                .addOption(OptionType.STRING, "player", "Minecraft username", true)
                                .addOption(OptionType.STRING, "reason", "Reason for the unban", true),
                        Commands.slash("tempban", "Temporarily ban a player")
                                .addOption(OptionType.STRING, "player", "Minecraft username", true)
                                .addOption(OptionType.STRING, "duration", "e.g. 2d, 12h, 30m, 1w", true)
                                .addOption(OptionType.STRING, "reason", "Reason for the ban", true),
                        Commands.slash("faction", "Open the interactive faction manager (staff only)")
                ).queue(null, err -> {});
            }
            plugin.getLogger().info("Discord bot connected as " + jda.getSelfUser().getName());
            Runnable cb = readyCallback;
            if (cb != null) {
                try { cb.run(); } catch (Throwable ignored) {}
            }
        }

        @Override
        public void onMessageReceived(MessageReceivedEvent event) {
            if (event.getAuthor().isBot()) return; // ignore ourselves and other bots
            User author = event.getAuthor();
            String content = event.getMessage().getContentRaw();
            Consumer<String> reply = msg -> event.getChannel().sendMessage(msg).queue(null, err -> {});

            if (event.getChannelType() == ChannelType.PRIVATE) {
                dmHandler.onDirectMessage(author.getId(), author.getEffectiveName(), content, reply);
            } else {
                // Pull the member's server nickname, highest role, and role colour so the in-game
                // relay can copy them. getMember() is populated from the message payload — no
                // privileged GUILD_MEMBERS intent needed.
                Member member = event.getMember();
                String displayName = member != null ? member.getEffectiveName() : author.getEffectiveName();
                String roleName = null;
                Integer roleColour = null;
                if (member != null) {
                    java.util.List<Role> roles = member.getRoles();
                    if (!roles.isEmpty()) roleName = roles.get(0).getName(); // getRoles() is highest-first
                    java.awt.Color colour = member.getColor();
                    if (colour != null) roleColour = colour.getRGB() & 0xFFFFFF;
                }
                guildHandler.onGuildMessage(event.getChannel().getId(), author.getId(),
                        displayName, roleName, roleColour, content, reply);
            }
        }

        @Override
        public void onGuildMemberRoleAdd(net.dv8tion.jda.api.events.guild.member.GuildMemberRoleAddEvent event) {
            fireRoleUpdate(event.getMember());
        }

        @Override
        public void onGuildMemberRoleRemove(net.dv8tion.jda.api.events.guild.member.GuildMemberRoleRemoveEvent event) {
            fireRoleUpdate(event.getMember());
        }

        private void fireRoleUpdate(Member member) {
            var handler = roleUpdateHandler;
            if (handler == null || member == null) return;
            java.util.Set<String> roleIds = member.getRoles().stream().map(Role::getId).collect(Collectors.toSet());
            try {
                handler.accept(member.getUser().getId(), roleIds);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
            // The interactive /faction command is handled by its own listener (it opens component menus
            // and modals, which must not be pre-deferred here).
            if ("faction".equals(event.getName())) return;
            event.deferReply(true).queue(null, err -> {}); // ephemeral; buys time for the server round-trip
            Map<String, String> options = new HashMap<>();
            for (OptionMapping option : event.getOptions()) options.put(option.getName(), option.getAsString());
            Consumer<String> reply = msg -> event.getHook().sendMessage(msg).queue(null, err -> {});
            Member member = event.getMember();
            Set<String> roleIds = member == null ? Set.of()
                    : member.getRoles().stream().map(Role::getId).collect(Collectors.toSet());
            slashHandler.onSlashCommand(event.getName(), event.getUser().getId(),
                    event.getUser().getEffectiveName(), roleIds, options, reply);
        }
    }
}
