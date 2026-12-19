package com.tricore.faction.war;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;

/**
 * Feeds KILLS-objective faction wars: when a player is killed by another player, the killer's faction scores
 * if the two factions are in an ACTIVE war. Purely a scoreboard — it never alters damage, PvP rules, or drops.
 */
public final class WarListener implements Listener {

    private final WarManager wars;

    public WarListener(WarManager wars) {
        this.wars = wars;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || killer.equals(victim)) return;
        wars.onKill(killer.getUniqueId(), victim.getUniqueId());
    }
}
