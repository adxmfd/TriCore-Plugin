package com.tricore.chat;

import com.tricore.config.Messages;
import com.tricore.faction.FactionManager;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Installs the TriCore chat renderer, and intercepts faction chat before it reaches global chat.
 *
 * <p>{@link #onFactionChat} runs at {@link EventPriority#LOW} (after the auth layer cancels an
 * unauthenticated player's chat at {@code LOWEST}) with {@code ignoreCancelled = true}: if the sender has
 * faction chat toggled on, the message is delivered to their faction members only and the event is
 * cancelled — the NORMAL renderer here and the MONITOR Discord relay are both {@code ignoreCancelled},
 * so a faction message can never leak to global chat or Discord.
 *
 * <p>{@link #onChat} sets the {@code renderer} for ordinary (non-faction) chat; it never cancels or
 * mutates the message.
 */
public final class ChatListener implements Listener {

    private final ChatManager chat;
    private final FactionManager factions;
    private final Messages messages;

    public ChatListener(ChatManager chat, FactionManager factions, Messages messages) {
        this.chat = chat;
        this.factions = factions;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFactionChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!factions.isFactionChat(player.getUniqueId())) return;
        FactionManager.Result r = factions.sendFactionChat(player, event.message());
        if (r != FactionManager.Result.OK) messages.send(player, "faction.not-in"); // sender auto-untoggled inside
        event.setCancelled(true); // never reaches global chat / Discord (both downstream handlers ignore cancelled)
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!chat.isEnabled()) return;
        // The source's typed message is passed through untouched; render() only wraps it in the format.
        event.renderer((source, sourceDisplayName, message, viewer) -> chat.render(source, message));
    }
}
