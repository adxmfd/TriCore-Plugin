package com.tricore.health;

import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

/**
 * Feeds player-dealt hits to the {@link HealthIndicatorManager}. Runs at MONITOR so the damage read is final
 * (after armor, effects, and the RPG combat layer), and never modifies the event.
 */
public final class HealthIndicatorListener implements Listener {

    private final HealthIndicatorManager manager;

    public HealthIndicatorListener(HealthIndicatorManager manager) {
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!manager.isEnabled()) return;
        if (!(event.getEntity() instanceof LivingEntity victim)) return;
        if (victim instanceof Player && !manager.includePlayers()) return;
        Player attacker = resolveAttacker(event.getDamager());
        if (attacker == null) return; // indicators are driven by a player observer/attacker
        manager.onHit(attacker, victim, event.getFinalDamage());
    }

    private Player resolveAttacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) return p;
        return null;
    }
}
