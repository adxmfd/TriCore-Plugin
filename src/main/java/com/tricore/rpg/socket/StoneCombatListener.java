package com.tricore.rpg.socket;

import com.tricore.rpg.combat.PvpPolicy;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.projectiles.ProjectileSource;

/**
 * The combat-side Stones that can't be a vanilla attribute (R8), reading the capped worn-set snapshot from
 * {@link StoneEffectService}:
 * <ul>
 *   <li><b>Fortitude</b> — reduce ALL incoming damage while below a health fraction.</li>
 *   <li><b>Feather</b> — reduce fall damage.</li>
 *   <li><b>Guard</b> — reduce melee damage from a hostile mob.</li>
 *   <li><b>Ward</b> — reduce projectile damage (mob / dispenser; never a player's arrow, so PvP is untouched).</li>
 *   <li><b>Precision</b> — the wielder's projectile deals bonus damage to a hostile mob (PvE-only).</li>
 *   <li><b>Recovery</b> — amplify ONLY natural (food/peaceful) regen — never a blanket healing multiplier.</li>
 * </ul>
 * All reductions compose multiplicatively (each reads the current damage), so they cap cleanly. A single
 * {@link EntityDamageEvent} handler covers every reduction and the offensive Precision case (they are mutually
 * exclusive per event — a victim is a player or a mob, never both).
 */
public final class StoneCombatListener implements Listener {

    private final JavaPlugin plugin;
    private final StoneEffectService stones;

    public StoneCombatListener(JavaPlugin plugin, StoneEffectService stones) {
        this.plugin = plugin;
        this.stones = stones;
    }

    private double fortitudeThreshold() {
        double t = plugin.getConfig().getDouble("dungeon.rpg.socket.fortitude-hp-threshold", 0.40);
        return Math.max(0.05, Math.min(0.95, t));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        Entity victim = e.getEntity();

        // ---- Defensive Stones (the victim is the player) --------------------------------------------------------
        if (victim instanceof Player player) {
            double mult = 1.0;

            double fort = stones.value(player, StoneStat.FORTITUDE);
            if (fort > 0) {
                AttributeInstance hp = player.getAttribute(Attribute.MAX_HEALTH);
                double max = hp != null ? hp.getValue() : 20.0;
                if (max > 0 && player.getHealth() / max <= fortitudeThreshold()) mult *= (1 - fort);
            }

            if (e.getCause() == EntityDamageEvent.DamageCause.FALL) {
                double feather = stones.value(player, StoneStat.FEATHER);
                if (feather > 0) mult *= (1 - feather);
            }

            if (e instanceof EntityDamageByEntityEvent be) {
                Entity damager = be.getDamager();
                // Guard — melee damage from a hostile mob (direct, non-projectile). Never from a player (PvP untouched).
                if (damager instanceof Enemy && !(damager instanceof Projectile)) {
                    double guard = stones.value(player, StoneStat.GUARD);
                    if (guard > 0) mult *= (1 - guard);
                }
                // Ward — projectile damage from a non-player source (mob/dispenser). A player's arrow is left alone.
                if (damager instanceof Projectile proj && projectileShooter(proj) == null) {
                    double ward = stones.value(player, StoneStat.WARD);
                    if (ward > 0) mult *= (1 - ward);
                }
            }

            if (mult < 1.0) e.setDamage(Math.max(0, e.getDamage() * mult));
            return; // a player victim is never also a Precision mob target
        }

        // ---- Offensive Precision (the wielder's projectile hit a hostile mob) -----------------------------------
        if (e instanceof EntityDamageByEntityEvent be && be.getDamager() instanceof Projectile proj) {
            Player shooter = projectileShooter(proj);
            if (shooter == null) return;
            if (!PvpPolicy.eligibleTarget(victim) || !(victim instanceof Enemy)) return; // PvE, hostile mobs only
            double precision = stones.value(shooter, StoneStat.PRECISION);
            if (precision > 0) e.setDamage(e.getDamage() * (1 + precision));
        }
    }

    /** Amplify only natural (food/peaceful) regen — never potions, golden apples, or other healing (Recovery Stone). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRegain(EntityRegainHealthEvent e) {
        if (!(e.getEntity() instanceof Player player)) return;
        EntityRegainHealthEvent.RegainReason r = e.getRegainReason();
        if (r != EntityRegainHealthEvent.RegainReason.SATIATED && r != EntityRegainHealthEvent.RegainReason.REGEN) return;
        double rec = stones.value(player, StoneStat.RECOVERY);
        if (rec > 0) e.setAmount(e.getAmount() * (1 + rec));
    }

    /** The player who shot {@code proj}, or null if a mob / dispenser / unknown source fired it. */
    private static Player projectileShooter(Projectile proj) {
        ProjectileSource src = proj.getShooter();
        return src instanceof Player p ? p : null;
    }
}
