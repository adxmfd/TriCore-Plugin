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
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.data.BlockData;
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
 * <b>Spearfall</b> — a <b>Spear</b> Tome (REDESIGN §R5 / {@code weapon-styles.md} §3.3). A forward-and-upward <b>leap</b>
 * that drives the spear <b>down</b> for an AoE impact where the wielder lands — a gap-closer that ends in a slam. The
 * leap rides {@link AbilityContext#launchGrace()} so the airtime is never read as flight, and the impact resolves after
 * a short airborne windup ({@code vfx.later}). <b>PvE-only</b>; the impact damage lands in one sanctioned window;
 * per-target damage ≤18.
 *
 * <p>Tier improvements ({@code tiers.md} §4.1, authored individually): <b>Forged</b> −1 s cooldown; <b>Tempered</b>
 * +leap distance and +1 block impact radius; <b>Masterwork</b> the impact briefly <b>Slows</b> struck foes (PvE-only
 * control). Works on any Spear (Spear has no Weapon Styles yet — {@link #supportedStyles()} is empty).
 */
public final class SpearfallAbility implements Ability {

    @Override public String id() { return "spearfall"; }
    @Override public String displayName() { return "Spearfall"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SPEAR); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("spearfall.cooldown-ms", 9000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;           // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("spearfall.damage", 9.0), 18.0);
        final double radius = ctx.cfgDouble("spearfall.radius", 3.5) + (ctx.atLeast(WeaponTier.TEMPERED) ? 1.0 : 0.0);
        final boolean slowImpact = ctx.atLeast(WeaponTier.MASTERWORK);   // Masterwork: impact briefly Slows
        double leapPower = ctx.cfgDouble("spearfall.leap-power", 0.95) + (ctx.atLeast(WeaponTier.TEMPERED) ? 0.15 : 0.0);
        int windup = (int) Math.max(6, ctx.cfgLong("spearfall.windup-ticks", 12)); // airborne time before the slam lands

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // LEAP: forward + upward, riding the launch grace so the airtime isn't flagged as flight.
        ctx.launchGrace();
        Vector leap = ctx.horizontalLook().multiply(leapPower).setY(0.55);
        player.setVelocity(leap);
        vfx.column(player.getEyeLocation(), 1.2, 5, Particle.CRIT);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_TRIDENT_THROW, 0.8f, 1.2f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f, 1.4f, 0));

        // IMPACT after the windup: drive the spear down for an AoE slam where the player now stands.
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
                ctx.abilityBurst(400, () -> {
                    for (LivingEntity t : targets) {
                        ctx.hit(t, damage);
                        if (slowImpact) t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 0, false, true));
                    }
                });
            }

            // Slam VFX: a driven-down column + ground crack + impact flash (particles only — no terrain damage).
            BlockData crack = center.clone().subtract(0, 1, 0).getBlock().getBlockData();
            if (crack.getMaterial().isAir()) crack = Material.STONE.createBlockData();
            vfx.column(center.clone().add(0, 0.2, 0), 2.0, 7, Particle.CLOUD);
            vfx.crackedGround(center, radius, 8, crack);
            vfx.impactBurst(center.clone().add(0, 0.2, 0), Particle.EXPLOSION, 2, 0.5, 0);
            vfx.dustBurst(center.clone().add(0, 0.3, 0), Color.fromRGB(190, 205, 225), 1.6f, 30, radius * 0.35);
            vfx.playSignature(center,
                    new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.8f, 0.9f, 0),
                    new SoundLayer(Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 1.1f, 0));
        });
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(190, 205, 225);
    }
}
