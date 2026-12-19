package com.tricore.gui;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Diverts a chat message into a pending {@link ChatPrompt} instead of broadcasting it. Runs at
 * {@link EventPriority#LOWEST} so it fires before the chat renderer ({@code ChatListener}) — a captured
 * prompt line is cancelled and never formatted or shown to other players.
 */
public final class ChatPromptListener implements Listener {

    private final ChatPrompt prompt;

    public ChatPromptListener(ChatPrompt prompt) {
        this.prompt = prompt;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!prompt.isAwaiting(event.getPlayer().getUniqueId())) return;
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        if (prompt.consume(event.getPlayer(), text)) {
            event.setCancelled(true);
        }
    }
}
