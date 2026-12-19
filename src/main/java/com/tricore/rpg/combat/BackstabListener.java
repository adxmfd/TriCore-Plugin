package com.tricore.rpg.combat;

import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.style.WeaponStyleService;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * <b>Dagger Backstab</b> (REDESIGN §R3) — the inherent Dagger mechanic: a genuine melee hit landed from <b>behind</b>
 * the target deals <b>×1.5</b> the legitimate damage. This is <b>not</b> Crit Damage or an RPG stat — it is a
 * <em>deterministic positional</em> multiplier that belongs specifically to the Dagger Weapon Style, and it scales
 * naturally with material/tier/enchantments because it multiplies the <b>real</b> {@link EntityDamageByEntityEvent}
 * damage (which already includes the material base, the Style/Tier attribute cadence, and Sharpness/enchant bonuses).
 *
 * <p><b>Never touches synthetic damage.</b> Only a direct {@link DamageCause#ENTITY_ATTACK} melee swing qualifies —
 * projectiles, sweep splashes, and Tome/AoE damage (dealt inside {@code AbilityContext.abilityBurst}, marked on the
 * {@link WatchdogBridge} synthetic guard) are excluded, so a Tome's synthetic AoE never silently receives Backstab
 * (a Dagger Tome that wants a backstab reward opts in explicitly). PvE by default (Lock #2 — inert vs players unless
 * {@code dungeon.rpg.style.dagger.backstab.pvp} is enabled). It is a damage <em>modifier</em>, not a synthetic hit, so
 * it is Watchdog-safe (no faster clicking, no reach change).
 */
public final class BackstabListener implements Listener {

    private final JavaPlugin plugin;
    private final WeaponStyleService styles;
    private final WatchdogBridge watchdog;

    public BackstabListener(JavaPlugin plugin, WeaponStyleService styles, WatchdogBridge watchdog) {
        this.plugin = plugin;
        this.styles = styles;
        this.watchdog = watchdog;
    }

    /**
     * Pure, unit-tested geometry: is the attacker within the victim's rear arc? Compares the victim's horizontal
     * facing (from its yaw) to the horizontal victim→attacker direction; a dot product below {@code rearDot} means the
     * attacker is behind. {@code rearDot} is negative (−0.35 ≈ a ~139° rear arc; −1.0 = only directly behind).
     */
    public static boolean isBehind(double victimYaw, double vx, double vz, double ax, double az, double rearDot) {
        double yaw = Math.toRadians(victimYaw);
        double fx = -Math.sin(yaw), fz = Math.cos(yaw); // victim horizontal facing unit vector
        double dx = ax - vx, dz = az - vz;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0e-4) return false; // occupying the same spot → not a meaningful backstab
        double dot = (fx * dx + fz * dz) / len; // cos(angle between facing and victim→attacker)
        return dot < rearDot;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMelee(EntityDamageByEntityEvent event) {
        if (!plugin.getConfig().getBoolean("dungeon.rpg.style.dagger.backstab.enabled", true)) return;
        if (event.getCause() != DamageCause.ENTITY_ATTACK) return; // direct melee only (not sweep/projectile/synthetic)
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (watchdog.isDealingSynthetic(attacker.getUniqueId())) return; // never on synthetic Tome/AoE damage

        Entity victimEntity = event.getEntity();
        if (!(victimEntity instanceof LivingEntity victim)) return;
        boolean pvp = plugin.getConfig().getBoolean("dungeon.rpg.style.dagger.backstab.pvp", false);
        if (victim instanceof Player && !pvp) return; // PvE by default (Lock #2)

        // Only a Dagger-styled weapon in the main hand backstabs (the weapon the swing came from).
        if (styles.styleOf(attacker.getInventory().getItemInMainHand()) != WeaponStyle.DAGGER) return;

        double rearDot = plugin.getConfig().getDouble("dungeon.rpg.style.dagger.backstab.rear-dot", -0.35);
        Location v = victim.getLocation(), a = attacker.getLocation();
        if (!isBehind(v.getYaw(), v.getX(), v.getZ(), a.getX(), a.getZ(), rearDot)) return;

        double mult = plugin.getConfig().getDouble("dungeon.rpg.style.dagger.backstab.multiplier", 1.5);
        event.setDamage(event.getDamage() * mult);

        // Cheap positional feedback so a landed backstab reads clearly (cosmetic; server-side).
        Location fx = victim.getLocation().add(0, victim.getHeight() * 0.6, 0);
        victim.getWorld().spawnParticle(Particle.CRIT, fx, 12, 0.25, 0.35, 0.25, 0.03);
        attacker.playSound(attacker.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.7f, 1.6f);
    }
}
