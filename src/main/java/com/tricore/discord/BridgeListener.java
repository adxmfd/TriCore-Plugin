package com.tricore.discord;

import com.tricore.chat.ChatManager;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Bukkit/Paper event listener for the server-&gt;Discord side of the {@link DiscordBridge}. It flattens
 * Adventure components to plain text (the bridge formats them into embeds for Discord) and forwards
 * chat, join, quit, and death events. All handlers run at {@link EventPriority#MONITOR} — we only
 * observe the final outcome and never modify or cancel anything.
 */
public final class BridgeListener implements Listener {

    private final DiscordBridge bridge;
    private final ChatManager chat;
    private final com.tricore.vanish.VanishManager vanish;

    public BridgeListener(DiscordBridge bridge, ChatManager chat, com.tricore.vanish.VanishManager vanish) {
        this.bridge = bridge;
        this.chat = chat;
        this.vanish = vanish;
    }

    /** Flattens an Adventure component to plain, unformatted text. */
    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    // AsyncChatEvent already fires off the main thread; the bridge's relay path is thread-safe.
    // ignoreCancelled: don't relay chat that another plugin (e.g. a mute) cancelled.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        // Mirror the player's in-game chat tag into Discord too.
        bridge.relayChat(e.getPlayer().getName(), chat.activeTagPlain(e.getPlayer()), plain(e.message()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        if (vanish != null && vanish.isVanished(e.getPlayer())) { bridge.refreshStatus(); return; } // stays "gone"
        bridge.relayJoin(e.getPlayer().getName());
        bridge.refreshStatus(); // update the live player count on the status message
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        // A vanished player already "left" (in-game + Discord) when they vanished — don't announce a second leave.
        if (vanish != null && vanish.isVanished(e.getPlayer())) { bridge.refreshStatus(); return; }
        bridge.relayQuit(e.getPlayer().getName());
        bridge.refreshStatus();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        // Paper's deathMessage() returns a Component (or null if the message was cleared).
        Component dm = e.deathMessage();
        bridge.relayDeath(dm == null ? "" : plain(dm));
    }
}
