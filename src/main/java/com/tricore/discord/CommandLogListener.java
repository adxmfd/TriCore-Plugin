package com.tricore.discord;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

/**
 * Mirrors commands run by staff to the Discord command-log channel. A player counts as staff when they
 * hold one of {@code discord.command-log.watched-permissions} — grant that node to your LuckPerms mod/
 * admin groups (or hand it out with the mod/admin title) to log their commands.
 */
public final class CommandLogListener implements Listener {

    private final DiscordBridge bridge;

    public CommandLogListener(DiscordBridge bridge) {
        this.bridge = bridge;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (bridge.shouldLogCommandsOf(event.getPlayer())) {
            bridge.relayCommandLog(event.getPlayer().getName(), event.getMessage());
        }
    }
}
