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
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Set;

/**
 * <b>Pinning Thrust</b> (R8) — a <b>SPEAR</b> single-target <b>control</b> Tome. One precise thrust that <b>pins</b> the
 * foe you face in place: moderate damage plus a deep, brief Slowness (a high amplifier ≈ a root) that stakes it to the
 * ground. Where Impaler is the spear's heavy single-target burst, Pinning Thrust is its lockdown — hold a dangerous
 * elite still for the party.
 *
 * <p><b>PvE-only</b> — it only strikes/roots {@link PvpPolicy#eligibleTarget} mobs (never a player); the hit lands in
 * one sanctioned {@link AbilityContext#abilityBurst} (spine §3.0); per-hit ≤18. Works on any spear.
 *
 * <p>Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> +1 block reach &amp; a longer pin ·
 * <b>Masterwork</b> the pinned foe is also afflicted with Mining Fatigue (a fully staked hold).
 */
public final class PinningThrustAbility implements Ability {

    @Override public String id() { return "pinning_thrust"; }
    @Override public String displayName() { return "Pinning Thrust"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SPEAR); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("pinning_thrust.cooldown-ms", 8000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final boolean tempered = ctx.atLeast(WeaponTier.TEMPERED);
        final double range = ctx.cfgDouble("pinning_thrust.range", 5.0) + (tempered ? 1.0 : 0.0);

        LivingEntity target = aimedMob(player, range);
        if (target == null) target = frontMob(player, range);
        if (target == null) {
            ctx.denied("No foe to pin.");
            return; // no cooldown burned when nothing is in front
        }
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final double damage = Math.min(ctx.cfgDouble("pinning_thrust.damage", 8.0), 18.0);
        final int pinTicks = ctx.cfgInt("pinning_thrust.pin-ticks", 50) + (tempered ? 25 : 0);
        final boolean cripple = ctx.atLeast(WeaponTier.MASTERWORK);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        final Vector look = ctx.horizontalLook();
        final LivingEntity foe = target;
        ctx.abilityBurst(300, () -> {
            ctx.hit(foe, damage);
            foe.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, pinTicks, 6, false, true)); // the pin (≈ root)
            if (cripple) foe.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, pinTicks, 2, false, true));
        });

        // A single steel thrust driven at the foe, staking it in place.
        Location eye = player.getEyeLocation().subtract(0, 0.2, 0);
        Location end = foe.getLocation().add(0, 1.0, 0);
        vfx.beam(eye, end, Color.fromRGB(170, 190, 210), 1.1f, 0.3);
        vfx.impactBurst(end, Particle.CRIT, 12, 0.25, 0.08);
        vfx.impactBurst(end, Particle.SWEEP_ATTACK, 1, 0, 0);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_TRIDENT_HIT_GROUND, 0.9f, 0.9f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_THROW, 0.7f, 0.8f, 0));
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
            if (perp2 > 1.3 * 1.3) continue;                    // narrow forward line
            if (proj < bestProj) { bestProj = proj; best = (LivingEntity) e; }
        }
        return best;
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(170, 190, 210);
    }
}
