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
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Whirlwind</b> (canon {@code tome_whirlwind}) — an <b>AXE</b> Tome. A spinning 360° cleave that strikes <b>every</b>
 * mob around the wielder for a flat hit. Its identity is <b>pure spin damage</b> — deliberately no knock-up (that is
 * Groundbreaker's identity) and no ground shockwave: just a fast blade-sweep ring at waist height, optionally a second
 * spin at Masterwork. <b>PvE-only</b> (targets filtered through {@link PvpPolicy#eligibleTarget}); each spin's damage is
 * dealt inside one sanctioned window (spine §3.0) so the multi-target hit never trips Watchdog.
 */
public final class WhirlwindAbility implements Ability {

    @Override public String id() { return "whirlwind"; }
    @Override public String displayName() { return "Whirlwind"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.AXE); }
    // supportedStyles() empty → any axe (axes have no Weapon Styles yet).
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        // Tier improvements: Forged −1s cd · Tempered +1 block radius · Masterwork a second spin.
        long cooldownMs = Math.max(500, ctx.cfgLong("whirlwind.cooldown-ms", 8000)
                - (ctx.atLeast(WeaponTier.FORGED) ? 1000 : 0));
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final double damage = Math.min(ctx.cfgDouble("whirlwind.damage", 6.0), 18.0);
        double radius = ctx.cfgDouble("whirlwind.radius", 4.0);
        if (ctx.atLeast(WeaponTier.TEMPERED)) radius += 1.0;
        final boolean secondSpin = ctx.atLeast(WeaponTier.MASTERWORK);
        final double r = Math.min(8.0, radius);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        spin(ctx, r, damage);
        if (secondSpin) {
            ctx.vfx().later(8, () -> {
                if (!player.isValid() || player.isDead()) return;
                spin(ctx, r, damage);
            });
        }
    }

    /** One 360° cleave: hit every mob within {@code radius} in a single sanctioned window, then draw the spin. */
    private void spin(AbilityContext ctx, double radius, double damage) {
        Player player = ctx.player();
        double r2 = radius * radius;
        Vector origin = player.getLocation().toVector();
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            if (e.getLocation().toVector().subtract(origin).lengthSquared() <= r2) targets.add((LivingEntity) e);
        }
        if (!targets.isEmpty()) {
            ctx.abilityBurst(400, () -> {
                for (LivingEntity t : targets) ctx.hit(t, damage);
            });
        }

        // A whirling ring of blade-sweeps at waist height — distinct from GroundSlam (no ground shockwave, no debris).
        AbilityVfxService vfx = ctx.vfx();
        Location center = player.getLocation().add(0, 1.0, 0);
        for (Vector o : AbilityVfxService.ringOffsets(radius * 0.85, 16)) {
            center.getWorld().spawnParticle(Particle.SWEEP_ATTACK, center.clone().add(o), 1, 0, 0, 0, 0);
        }
        vfx.ring(center, radius * 0.85, 20, Color.fromRGB(220, 235, 255), 1.1f);
        vfx.impactBurst(center, Particle.CRIT, 24, radius * 0.5, 0.05);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 0.8f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_RIPTIDE_1, 0.7f, 1.4f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(220, 235, 255);
    }
}
