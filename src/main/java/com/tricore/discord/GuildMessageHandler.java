package com.tricore.discord;

import java.util.function.Consumer;

/** Called on a JDA thread when the bot receives a message in a guild (server) text channel. */
@FunctionalInterface
public interface GuildMessageHandler {

    /**
     * @param channelId   the Discord channel's snowflake ID (used to tell chat vs. console channel apart)
     * @param userId      the author's Discord user ID (for the console command allowlist)
     * @param displayName the author's server nickname (falls back to their username)
     * @param roleName    the author's highest role name, or null if they have none
     * @param roleColour  the author's role colour as 0xRRGGBB, or null if uncoloured
     * @param content     the raw message content
     * @param reply       sends a message back to the same channel; safe to call from any thread
     */
    void onGuildMessage(String channelId, String userId, String displayName, String roleName,
                        Integer roleColour, String content, Consumer<String> reply);
}
