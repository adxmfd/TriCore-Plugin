package com.tricore.tab;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Applies the custom TAB list name and header/footer to each player as they join.
 *
 * <p>Runs at {@link EventPriority#MONITOR}: this handler only reads the join and pushes list state,
 * so it observes the final, uncancelled join after every other plugin has had its say (e.g. the auth
 * layer). The repeating refresh in {@link TabManager} then keeps the name current thereafter.
 */
public final class TabListener implements Listener {

    private final TabManager tab;

    public TabListener(TabManager tab) {
        this.tab = tab;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        tab.onJoin(event.getPlayer());
    }
}
