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

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Shield Slam</b> (R8) — a <b>SHIELD</b> <b>AoE control</b> Tome. Drive the shield edge into the ground: every nearby
 * foe is knocked back and briefly stunned. It is the crowd-control answer to Shield Bash's single-target stun — a
 * point-blank shockwave that buys the whole party a beat, not just one lockdown. Light damage; the value is the AoE
 * knock + stun.
 *
 * <p><b>PvE-only</b> — only {@link PvpPolicy#eligibleTarget} mobs are struck/CC'd (never a player); all foes are handled
 * in one sanctioned {@link AbilityContext#abilityBurst} (spine §3.0); per-hit ≤18.
 *
 * <p>Activation is <b>SNEAK + right-click</b> (a plain right-click still raises the vanilla block). Tier improvements:
 * <b>Forged</b> −1 s cooldown · <b>Tempered</b> +1 block radius · <b>Masterwork</b> a longer, deeper stun.
 */
public final class ShieldSlamAbility implements Ability {

    @Override public String id() { return "shield_slam"; }
    @Override public String displayName() { return "Shield Slam"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SHIELD); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("shield_slam.cooldown-ms", 10000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("shield_slam.damage", 4.0), 18.0);
        final double radius = ctx.cfgDouble("shield_slam.radius", 4.5) + (ctx.atLeast(WeaponTier.TEMPERED) ? 1.0 : 0.0);
        final double knockback = ctx.cfgDouble("shield_slam.knockback", 0.8);
        final boolean masterwork = ctx.atLeast(WeaponTier.MASTERWORK);
        final int stunTicks = ctx.cfgInt("shield_slam.stun-ticks", 30) + (masterwork ? 25 : 0);
        final int stunAmp = masterwork ? 6 : 4;

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        final Location center = player.getLocation();
        final Vector origin = center.toVector();
        final double r2 = radius * radius;
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            if (e.getLocation().toVector().subtract(origin).lengthSquared() <= r2) targets.add((LivingEntity) e);
        }
        if (!targets.isEmpty()) {
            ctx.abilityBurst(400, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    Vector out = t.getLocation().toVector().subtract(origin).setY(0);
                    if (out.lengthSquared() < 1.0e-4) out = ctx.horizontalLook();
                    t.setVelocity(out.normalize().multiply(knockback).setY(0.32));
                    t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, stunTicks, stunAmp, false, true));
                }
            });
        }

        // A metallic ground-slam shock: an expanding guard ring + a heavy clang.
        vfx.ring(center.clone().add(0, 0.2, 0), radius, Math.max(18, (int) (radius * 6)), Color.fromRGB(170, 185, 205), 1.4f);
        vfx.impactBurst(center.clone().add(0, 0.3, 0), Particle.CRIT, 20, radius * 0.4, 0.05);
        vfx.impactBurst(center.clone().add(0, 0.2, 0), Particle.CLOUD, 10, radius * 0.35, 0.02);
        vfx.playSignature(center,
                new SoundLayer(Sound.ITEM_SHIELD_BLOCK, 1.0f, 0.6f, 0),
                new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.7f, 1.2f, 0),
                new SoundLayer(Sound.ENTITY_IRON_GOLEM_ATTACK, 0.8f, 0.9f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(170, 185, 205);
    }
}
