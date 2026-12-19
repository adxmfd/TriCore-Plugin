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
 * <b>Maelstrom</b> (R8) — a <b>TRIDENT</b> <b>AoE control</b> Tome. Conjure a swirling vortex of water that <b>drags
 * every nearby foe inward</b> toward the wielder and briefly Slows them, gathering a scattered pack into one clump for a
 * follow-up AoE. It is the deliberate inverse of Tidal Surge (which washes foes away): where Surge scatters, Maelstrom
 * <b>collects</b>. Light damage; the value is the gather + Slow, not the numbers.
 *
 * <p><b>PvE-only</b> — it only affects {@link PvpPolicy#eligibleTarget} mobs (never a player); all foes are pulled/hit
 * in one sanctioned {@link AbilityContext#abilityBurst} (spine §3.0); per-hit ≤18.
 *
 * <p>Activation is <b>SNEAK + right-click</b> (a plain right-click still throws the trident). Tier improvements:
 * <b>Forged</b> −1 s cooldown · <b>Tempered</b> +1 block radius · <b>Masterwork</b> a stronger, longer undertow Slow.
 */
public final class MaelstromAbility implements Ability {

    @Override public String id() { return "maelstrom"; }
    @Override public String displayName() { return "Maelstrom"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.TRIDENT); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("maelstrom.cooldown-ms", 10000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("maelstrom.damage", 5.0), 18.0);
        final double radius = ctx.cfgDouble("maelstrom.radius", 6.0) + (ctx.atLeast(WeaponTier.TEMPERED) ? 1.0 : 0.0);
        final double pull = ctx.cfgDouble("maelstrom.pull-power", 0.7);
        final boolean masterwork = ctx.atLeast(WeaponTier.MASTERWORK);
        final int slowTicks = masterwork ? 60 : 35;
        final int slowAmp = masterwork ? 1 : 0;

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        final Vector origin = player.getLocation().toVector();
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
                    Vector in = origin.clone().subtract(t.getLocation().toVector()).setY(0);
                    if (in.lengthSquared() > 1.0e-4) t.setVelocity(in.normalize().multiply(pull).setY(0.12)); // dragged inward
                    t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, slowTicks, slowAmp, false, true));
                }
            });
        }

        // A swirling vortex: two counter-rotating water rings closing inward + a churning roar.
        Location center = player.getLocation().add(0, 0.3, 0);
        for (int ring = 0; ring < 2; ring++) {
            double rr = radius * (ring == 0 ? 0.9 : 0.55);
            for (Vector o : AbilityVfxService.ringOffsets(rr, Math.max(12, (int) (rr * 5)))) {
                vfx.impactBurst(center.clone().add(o), Particle.SPLASH, 3, 0.1, 0.02);
                center.getWorld().spawnParticle(Particle.BUBBLE, center.clone().add(o), 2, 0.05, 0.1, 0.05, 0.02);
            }
        }
        vfx.ring(center, radius * 0.9, Math.max(16, (int) (radius * 6)), Color.fromRGB(70, 150, 210), 1.3f);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 0.9f, 0.8f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_RIPTIDE_2, 0.8f, 0.7f, 0),
                new SoundLayer(Sound.ENTITY_GENERIC_SPLASH, 0.7f, 1.0f, 2));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(70, 150, 210);
    }
}
