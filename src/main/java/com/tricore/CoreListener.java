package com.tricore;

import com.tricore.chat.ChatManager;
import com.tricore.faction.FactionManager;
import com.tricore.gui.ChatPrompt;
import com.tricore.home.HomeManager;
import com.tricore.tpa.TpaManager;
import com.tricore.trade.TradeManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Lifecycle glue that isn't auth-specific: warm the home + chat-prefs caches on join and tear down
 * per-player state (home cache, chat cache, pending TPA requests) on quit.
 */
public final class CoreListener implements Listener {

    private final HomeManager homes;
    private final TpaManager tpa;
    private final ChatManager chat;
    private final FactionManager factions;
    private final ChatPrompt chatPrompt;
    private final TradeManager trade;

    public CoreListener(HomeManager homes, TpaManager tpa, ChatManager chat, FactionManager factions,
                        ChatPrompt chatPrompt, TradeManager trade) {
        this.homes = homes;
        this.tpa = tpa;
        this.chat = chat;
        this.factions = factions;
        this.chatPrompt = chatPrompt;
        this.trade = trade;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        homes.loadPlayer(event.getPlayer().getUniqueId());
        chat.loadPlayer(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        homes.unloadPlayer(event.getPlayer().getUniqueId());
        chat.unloadPlayer(event.getPlayer().getUniqueId());
        tpa.handleQuit(event.getPlayer());
        factions.handleQuit(event.getPlayer().getUniqueId());
        trade.handleQuit(event.getPlayer());
        chatPrompt.clear(event.getPlayer().getUniqueId());
    }
}
