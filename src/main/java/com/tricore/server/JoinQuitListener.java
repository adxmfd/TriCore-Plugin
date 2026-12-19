package com.tricore.server;

import com.tricore.config.Messages;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Applies a consistent, configurable server join/leave broadcast ({@code general.join-message} /
 * {@code general.quit-message}) so the two always MATCH each other — and match the {@code /vanish} fake
 * messages, which use the same style. Setting the plain {@code <player>} name (rather than the team-styled
 * display name) also keeps the name colour identical across join, leave and vanish.
 *
 * <p>Runs at {@code NORMAL} priority so the vanish listener (HIGH/MONITOR) can still suppress the message for a
 * vanished player afterwards. A blank message key leaves the vanilla message untouched.
 */
public final class JoinQuitListener implements Listener {

    private final Messages messages;

    public JoinQuitListener(Messages messages) {
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onJoin(PlayerJoinEvent event) {
        Component msg = messages.getOrNull("general.join-message", Messages.ph("player", event.getPlayer().getName()));
        if (msg != null) event.joinMessage(msg);
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onQuit(PlayerQuitEvent event) {
        Component msg = messages.getOrNull("general.quit-message", Messages.ph("player", event.getPlayer().getName()));
        if (msg != null) event.quitMessage(msg);
    }
}
