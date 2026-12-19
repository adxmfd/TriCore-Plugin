package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.style.WeaponStyle;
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
 * <b>Fan of Knives</b> — the Dagger's signature Tome (REDESIGN §R2.7). A spray of spectral daggers fans out in a
 * forward cone, striking every foe caught in it for a light, fast hit — the Dagger's rapid crowd fantasy, distinct
 * from Cleave's single travelling crescent (Daggers can't use Cleave). <b>Dagger-only</b> and <b>PvE-only</b>; all
 * hits land in one sanctioned window so the multi-target burst never trips Watchdog kill-aura.
 */
public final class FanOfKnivesAbility implements Ability {

    @Override public String id() { return "fan_of_knives"; }
    @Override public String displayName() { return "Fan of Knives"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    @Override public Set<WeaponStyle> supportedStyles() { return Set.of(WeaponStyle.DAGGER); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        // Tier improvements (R4, authored individually): Forged +1 knife · Tempered −1s cd · Masterwork crippling Weakness.
        long cooldownMs = ctx.cfgLong("fan_of_knives.cooldown-ms", 5000);
        if (ctx.atLeast(WeaponTier.TEMPERED)) cooldownMs -= 1000;
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("fan_of_knives.damage", 5.0), 18.0);
        final double radius = ctx.cfgDouble("fan_of_knives.radius", 6.0);
        final double arc = ctx.cfgDouble("fan_of_knives.arc-degrees", 70.0);
        final int knives = Math.max(3, ctx.cfgInt("fan_of_knives.knives", 5)) + (ctx.atLeast(WeaponTier.FORGED) ? 1 : 0);
        final boolean weaken = ctx.atLeast(WeaponTier.MASTERWORK);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        Vector look = ctx.horizontalLook();
        Vector origin = player.getLocation().toVector();
        double r2 = radius * radius;
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(origin).setY(0);
            double d2 = to.lengthSquared();
            if (d2 > r2) continue;
            if (d2 < 1.0e-6 || Math.toDegrees(look.angle(to)) <= arc / 2.0) targets.add((LivingEntity) e);
        }
        if (!targets.isEmpty()) {
            ctx.abilityBurst(400, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    if (weaken) t.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 40, 0, false, true));
                    vfx.impactBurst(t.getLocation().add(0, 1.0, 0), Particle.CRIT, 6, 0.3, 0.05);
                }
            });
        }

        // Spectral daggers fanning out along the cone.
        Location eye = player.getEyeLocation().subtract(0, 0.2, 0);
        Color steel = Color.fromRGB(210, 225, 240);
        for (Vector o : AbilityVfxService.arcOffsets(look, radius, arc, knives)) {
            Location tip = eye.clone().add(o.getX(), 0, o.getZ());
            vfx.beam(eye, tip, steel, 0.9f, 0.5);
            vfx.impactBurst(tip, Particle.SWEEP_ATTACK, 1, 0, 0);
        }
        vfx.dustBurst(eye, steel, 1.0f, 20, 0.4);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 1.7f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_THROW, 0.6f, 1.9f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_THROW, 0.5f, 2.0f, 2));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(210, 225, 240);
    }
}
