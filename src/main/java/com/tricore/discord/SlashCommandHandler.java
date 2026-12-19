package com.tricore.discord;

import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Called on a JDA thread when a moderator invokes one of TriCore's Discord slash commands. */
@FunctionalInterface
public interface SlashCommandHandler {

    /**
     * @param name     the slash command name (e.g. "mc", "ban")
     * @param userId   the invoker's Discord user ID (for the allowlist)
     * @param username the invoker's display name
     * @param roleIds  the invoker's Discord role IDs (for the mod-role check)
     * @param options  option name -> value (e.g. {"player": "Steve", "reason": "griefing"})
     * @param reply    sends the (deferred) response back to Discord; safe to call from any thread
     */
    void onSlashCommand(String name, String userId, String username, Set<String> roleIds,
                        Map<String, String> options, Consumer<String> reply);
}
