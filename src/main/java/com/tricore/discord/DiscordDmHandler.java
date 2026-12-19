package com.tricore.discord;

import java.util.function.Consumer;

/**
 * Callback for a direct message received by the TriCore Discord bot. Invoked on a JDA gateway
 * thread, so any game-state changes the handler makes must be hopped to the Bukkit main thread by
 * the handler itself — {@link DiscordBot} only bridges JDA to this callback and never touches the
 * server directly.
 */
@FunctionalInterface
public interface DiscordDmHandler {
    /**
     * Called on a JDA thread when the bot receives a direct message.
     * @param userId   the Discord user's snowflake ID (never null)
     * @param username the Discord user's display name (for logging/messages)
     * @param content  the raw message content
     * @param reply    send a DM reply back to this user; safe to call from any thread
     */
    void onDirectMessage(String userId, String username, String content, Consumer<String> reply);
}
