package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.vfx.AbilityVfxService;
import com.tricore.rpg.vfx.AbilityVfxService.SoundLayer;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Set;

/**
 * <b>Executioner's Chop</b> (R8) — an <b>AXE</b> single-target <b>execution</b> Tome. One committed overhead chop on the
 * foe you face: heavy on any target, but <b>lethal against the wounded</b> — a foe already below a low health fraction
 * takes a much larger finishing blow (still clamped to the spine §3 ≤18 ceiling). Landing the kill <b>refunds</b> part
 * of the cooldown, rewarding an executioner's tempo. This is the axe's answer to a mob on its last legs — a precise
 * finisher, not another AoE swing.
 *
 * <p><b>PvE-only</b> — it only strikes {@link PvpPolicy#eligibleTarget} mobs (never a player); the hit lands in one
 * sanctioned {@link AbilityContext#abilityBurst} (spine §3.0); per-hit ≤18. Works on any axe.
 *
 * <p>Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> a higher execute threshold (finishes tougher
 * foes) · <b>Masterwork</b> a larger cooldown refund on a kill (chain executions).
 */
public final class ExecutionerAbility implements Ability {

    @Override public String id() { return "executioner"; }
    @Override public String displayName() { return "Executioner's Chop"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.AXE); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("executioner.cooldown-ms", 8000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double range = ctx.cfgDouble("executioner.range", 3.5);

        // The facing mob: the one aimed at, else the nearest eligible foe in the frontal line within range.
        LivingEntity target = aimedMob(player, range);
        if (target == null) target = frontMob(player, range);
        if (target == null) {
            ctx.denied("No foe to execute.");
            return; // no cooldown burned when nothing is in front
        }
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final double damage = Math.min(ctx.cfgDouble("executioner.damage", 9.0), 18.0);
        final double executeDamage = Math.min(ctx.cfgDouble("executioner.execute-damage", 18.0), 18.0);
        double threshold = clamp01(ctx.cfgDouble("executioner.execute-threshold", 0.35));
        if (ctx.atLeast(WeaponTier.TEMPERED)) threshold = Math.min(0.6, threshold + 0.15); // Tempered: finishes tougher foes
        final double execThreshold = threshold;
        long refund = ctx.cfgLong("executioner.kill-refund-ms", 3000);
        if (ctx.atLeast(WeaponTier.MASTERWORK)) refund += 2000;             // Masterwork: bigger refund on a kill
        final long killRefund = refund;

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        final LivingEntity foe = target;
        AttributeInstance tm = foe.getAttribute(Attribute.MAX_HEALTH);
        double tMax = tm != null ? tm.getValue() : foe.getHealth();
        final boolean execute = tMax > 0 && foe.getHealth() <= tMax * execThreshold;
        ctx.abilityBurst(300, () -> {
            ctx.hit(foe, execute ? executeDamage : damage);
            // A kill returns tempo — refund part of the cooldown so an executioner can chain finishers.
            if ((foe.isDead() || foe.getHealth() <= 0.0) && killRefund > 0) ctx.refund(id(), killRefund);
        });

        // A heavy downward chop: a driven column + a decisive impact flash, redder on the execute.
        Location impact = foe.getLocation().add(0, 1.0, 0);
        Color hue = execute ? Color.fromRGB(200, 30, 30) : Color.fromRGB(180, 90, 70);
        vfx.column(impact.clone().add(0, 0.8, 0), 1.6, 6, Particle.CRIT);
        vfx.impactBurst(impact, Particle.CRIT, execute ? 24 : 12, 0.35, 0.12);
        vfx.dustBurst(impact, hue, 1.5f, execute ? 24 : 12, 0.3);
        if (execute) vfx.impactBurst(impact, Particle.SOUL_FIRE_FLAME, 14, 0.3, 0.05);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 0.8f, 0),
                new SoundLayer(execute ? Sound.ENTITY_WARDEN_SONIC_BOOM : Sound.ENTITY_IRON_GOLEM_ATTACK,
                        execute ? 0.7f : 0.9f, execute ? 1.4f : 0.9f, 0));
    }

    /** The eligible mob the player is directly aiming at within {@code range}, or null. */
    private static LivingEntity aimedMob(Player player, double range) {
        RayTraceResult ray = player.rayTraceEntities((int) Math.ceil(range));
        if (ray != null && ray.getHitEntity() instanceof LivingEntity le && PvpPolicy.eligibleTarget(le)) {
            return le;
        }
        return null;
    }

    /** The nearest eligible mob in a narrow frontal line within {@code range} (fallback when the ray misses). */
    private static LivingEntity frontMob(Player player, double range) {
        Vector look = player.getEyeLocation().getDirection().setY(0);
        if (look.lengthSquared() < 1.0e-6) return null;
        look.normalize();
        Vector origin = player.getLocation().toVector();
        LivingEntity best = null;
        double bestProj = Double.MAX_VALUE;
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(origin).setY(0);
            double proj = to.dot(look);
            if (proj <= 0 || proj > range) continue;
            double perp2 = to.lengthSquared() - proj * proj;
            if (perp2 > 1.5 * 1.5) continue;                    // narrow forward line
            if (proj < bestProj) { bestProj = proj; best = (LivingEntity) e; }
        }
        return best;
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1.0);
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(200, 30, 30);
    }
}
