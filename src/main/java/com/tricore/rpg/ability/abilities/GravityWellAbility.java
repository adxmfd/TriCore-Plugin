package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.style.WeaponStyle;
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
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Gravity Well</b> — the baked mechanic of the <b>Astral Singularity</b> Boss Unique
 * ({@code bossunique_voidkeeper}, boss-uniques Phase 10 §3.5). A <b>telegraphed pull-then-collapse</b>: on
 * right-click a collapsing well is telegraphed at the wielder's feet and, over a short windup, drags every nearby mob
 * inward ({@code setVelocity} toward the centre, PvE-only, no damage); when the windup ends the well <b>detonates</b>
 * in one sanctioned {@link AbilityContext#abilityBurst} (spine §3.0) — damaging and hurling back everything caught in
 * it. Modelled on {@link GroundSlamAbility}'s windup→impact showcase, but with an inward pull instead of a slam.
 *
 * <p><b>PvE-only</b> ({@link PvpPolicy#eligibleTarget}): neither the pull nor the collapse ever touches a player. The
 * collapse per-hit is clamped to the spine §3 <b>≤18</b> ceiling. A Boss Unique is <b>not tiered</b>, so there is no
 * Forged/Tempered/Masterwork branching here. It accepts <b>any Sword style</b> ({@code supportedStyles()} empty); the
 * Singularity is minted on a {@code NETHERITE_SWORD} carrying its own {@link WeaponStyle#ASTRAL_SINGULARITY} caster
 * style (a sword right-click has no vanilla side effect), dispatched RIGHT_CLICK by {@code WeaponInteractionListener}.
 */
public final class GravityWellAbility implements Ability {

    @Override public String id() { return "gravity_well"; }
    @Override public String displayName() { return "Gravity Well"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    @Override public Set<WeaponStyle> supportedStyles() { return Set.of(); } // every sword style
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("gravity_well.cooldown-ms", 40000);
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("gravity_well.damage", 12.0), 18.0);
        final double radius = Math.min(9.0, ctx.cfgDouble("gravity_well.radius", 7.0));
        final double pull = ctx.cfgDouble("gravity_well.pull-strength", 0.9);
        final double knockback = ctx.cfgDouble("gravity_well.knockback", 0.7);
        final int windup = (int) Math.max(6, ctx.cfgLong("gravity_well.windup-ticks", 20));

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // --- TELEGRAPH: a collapsing void ring at the well's centre over the windup (astral-violet) ---
        final Color voidPurple = Color.fromRGB(90, 40, 140);
        final Color astralViolet = Color.fromRGB(140, 80, 200);
        Location center0 = player.getLocation();
        vfx.telegraphRing(center0, radius, windup, voidPurple);
        vfx.chargeUp(center0, radius * 0.8, windup, astralViolet);
        vfx.playSignature(center0,
                new SoundLayer(Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 0.5f, 0),
                new SoundLayer(Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 0.6f, 0));

        // --- PULL over the windup: each pull tick drags eligible mobs toward the centre (PvE-only, no damage) ---
        final int pullTicks = Math.max(2, windup / 2);
        final int step = Math.max(1, windup / pullTicks);
        for (int i = 0; i < pullTicks; i++) {
            vfx.later(i * step, () -> {
                if (!player.isValid() || player.isDead()) return;
                Location c = player.getLocation();
                Vector cv = c.toVector();
                for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
                    if (!PvpPolicy.eligibleTarget(e)) continue;
                    Vector toCenter = cv.clone().subtract(e.getLocation().toVector());
                    if (toCenter.lengthSquared() < 0.25) continue; // already at the core — don't jitter
                    e.setVelocity(toCenter.normalize().multiply(pull));
                }
                vfx.ring(c.clone().add(0, 0.3, 0), radius * 0.5, 24, astralViolet, 1.2f);
                vfx.impactBurst(c.clone().add(0, 0.6, 0), Particle.PORTAL, 18, 0.4, 0.3);
            });
        }

        // --- COLLAPSE after the windup: one sanctioned burst — damage + outward knock ---
        vfx.later(windup, () -> {
            if (!player.isValid() || player.isDead()) return;
            Location center = player.getLocation();
            Vector origin = center.toVector();
            double r2 = radius * radius;
            List<LivingEntity> targets = new ArrayList<>();
            for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
                if (!PvpPolicy.eligibleTarget(e)) continue;
                if (e.getLocation().toVector().subtract(origin).lengthSquared() <= r2) targets.add((LivingEntity) e);
            }
            if (!targets.isEmpty()) {
                ctx.abilityBurst(500, () -> {
                    for (LivingEntity t : targets) {
                        ctx.hit(t, damage);
                        Vector out = t.getLocation().toVector().subtract(origin).setY(0);
                        if (out.lengthSquared() < 1.0e-4) out = player.getLocation().getDirection().setY(0);
                        out = out.normalize().multiply(knockback).setY(0.45);
                        t.setVelocity(out);
                        vfx.impactBurst(t.getLocation().add(0, 1.0, 0), Particle.PORTAL, 12, 0.3, 0.4);
                    }
                });
            }

            // implosion → detonation VFX (a null crack draws the dust ring without block debris)
            vfx.groundShockwave(center, 0.8, radius, 10, astralViolet, null);
            vfx.impactBurst(center.clone().add(0, 0.4, 0), Particle.EXPLOSION, 2, 0.5, 0);
            vfx.impactBurst(center.clone().add(0, 0.6, 0), Particle.PORTAL, 40, 0.6, 0.4);
            vfx.dustBurst(center.clone().add(0, 0.6, 0), astralViolet, 1.8f, 30, 0.6);
            vfx.playSignature(center,
                    new SoundLayer(Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.5f, 0),
                    new SoundLayer(Sound.ENTITY_GENERIC_EXPLODE, 0.9f, 0.7f, 0),
                    new SoundLayer(Sound.ENTITY_WITHER_SHOOT, 0.7f, 0.6f, 1));
        });
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(140, 80, 200);
    }
}
