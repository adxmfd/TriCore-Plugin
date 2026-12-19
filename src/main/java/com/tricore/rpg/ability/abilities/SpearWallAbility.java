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
import org.bukkit.util.Vector;

import java.util.Set;

/**
 * <b>Spear Wall</b> (R8) — a <b>SPEAR</b> <b>defensive/control</b> Tome. Plant the spear and brace: the wielder gains
 * brief <b>Resistance</b>, and every foe in the frontal arc is <b>repelled</b> — shoved back off the point and briefly
 * <b>Slowed</b>. It is the spear's "keep them at bay" fantasy: not a damaging sweep (that is Whirl-Glaive), but a
 * peel/spacing tool that buys the line a moment.
 *
 * <p>The Resistance lands on the wielder only (allowed); the repel/Slow is <b>PvE-only</b> ({@link PvpPolicy#eligibleTarget}
 * — never a player) and deals <b>no</b> damage, so no {@link AbilityContext#abilityBurst} is opened.
 *
 * <p>Activation is <b>SNEAK + right-click</b> (a plain right-click leaves the spear's vanilla jab untouched). Works on
 * any spear. Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> +1 Resistance level &amp; wider arc ·
 * <b>Masterwork</b> a longer, stronger repel Slow.
 */
public final class SpearWallAbility implements Ability {

    @Override public String id() { return "spear_wall"; }
    @Override public String displayName() { return "Spear Wall"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SPEAR); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("spear_wall.cooldown-ms", 11000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final boolean tempered = ctx.atLeast(WeaponTier.TEMPERED);

        int duration = ctx.cfgInt("spear_wall.duration-ticks", 100);
        int resistanceAmp = Math.min(3, ctx.cfgInt("spear_wall.resistance-amp", 0) + (tempered ? 1 : 0));
        double radius = ctx.cfgDouble("spear_wall.radius", 5.0);
        double arcDeg = ctx.cfgDouble("spear_wall.arc-degrees", 110.0) + (tempered ? 30.0 : 0.0);
        double knockback = ctx.cfgDouble("spear_wall.knockback", 0.8);
        int slowTicks = ctx.cfgInt("spear_wall.slow-ticks", 40) + (ctx.atLeast(WeaponTier.MASTERWORK) ? 30 : 0);
        int slowAmp = ctx.atLeast(WeaponTier.MASTERWORK) ? 2 : 1;

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // Brace (self-buff only).
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, duration, resistanceAmp, false, true));

        // Repel the frontal arc (PvE-only, no damage).
        final Vector look = ctx.horizontalLook();
        final Vector origin = player.getLocation().toVector();
        final double cosHalf = Math.cos(Math.toRadians(arcDeg) / 2.0);
        final double r2 = radius * radius;
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(origin).setY(0);
            double lenSq = to.lengthSquared();
            if (lenSq > r2 || lenSq < 1.0e-6) continue;
            if (to.clone().normalize().dot(look) < cosHalf) continue; // outside the frontal arc
            LivingEntity le = (LivingEntity) e;
            le.setVelocity(to.normalize().multiply(knockback).setY(0.28));
            le.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, slowTicks, slowAmp, false, true));
        }

        // A braced line of spearpoints fanning across the front + a shield-clang plant.
        Location feet = player.getLocation().add(0, 0.4, 0);
        for (Vector o : AbilityVfxService.arcOffsets(look, radius * 0.8, arcDeg, 11)) {
            vfx.dustBurst(feet.clone().add(o.getX(), 0.4, o.getZ()), Color.fromRGB(190, 205, 225), 1.2f, 3, 0.1);
        }
        vfx.impactBurst(player.getEyeLocation().add(look.clone().multiply(1.5)), Particle.SWEEP_ATTACK, 1, 0, 0);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_SHIELD_BLOCK, 0.9f, 0.8f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_RETURN, 0.7f, 0.9f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.7f, 1.0f, 0));
    }

    /** Floating-damage-number tint (no synthetic damage; kept themed for consistency). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(190, 205, 225);
    }
}
