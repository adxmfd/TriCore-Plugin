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
import org.bukkit.World;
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
 * <b>Whirl-Glaive</b> — a <b>Spear</b> Tome (REDESIGN §R5 / {@code weapon-styles.md} §3.3). A wide sweeping glaive spin
 * that strikes <b>every foe in a large radius</b> around the wielder — the Spear's crowd-clear answer, where the long
 * reach makes the sweep enormous (the counterpart to Impaler's single-point thrust). <b>PvE-only</b>; all foes are hit
 * in one sanctioned window; per-target damage ≤18.
 *
 * <p>Tier improvements ({@code tiers.md} §4.1, authored individually): <b>Forged</b> −1 s cooldown; <b>Tempered</b> +1
 * block sweep radius; <b>Masterwork</b> the sweep <b>knocks foes back and briefly Slows</b> them (PvE-only control).
 * Works on any Spear (Spear has no Weapon Styles yet — {@link #supportedStyles()} is empty).
 */
public final class WhirlGlaiveAbility implements Ability {

    @Override public String id() { return "whirl_glaive"; }
    @Override public String displayName() { return "Whirl-Glaive"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SPEAR); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("whirl_glaive.cooldown-ms", 8000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;           // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("whirl_glaive.damage", 7.0), 18.0);
        final double radius = ctx.cfgDouble("whirl_glaive.radius", 4.5) + (ctx.atLeast(WeaponTier.TEMPERED) ? 1.0 : 0.0);
        final boolean control = ctx.atLeast(WeaponTier.MASTERWORK);      // Masterwork: brief knock + Slow

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        final Location center = player.getLocation();
        final Vector origin = center.toVector();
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
                    if (control) {
                        Vector out = t.getLocation().toVector().subtract(origin).setY(0);
                        if (out.lengthSquared() < 1.0e-4) out = ctx.horizontalLook();
                        t.setVelocity(out.normalize().multiply(0.45).setY(0.28));
                        t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 0, false, true));
                    }
                }
            });
        }

        // A blade that sweeps a full circle over three quick frames (a spin the reach makes read as wide).
        final World w = center.getWorld();
        final Vector look = ctx.horizontalLook();
        final double baseAngle = Math.atan2(look.getZ(), look.getX());
        final Location spinAt = center.clone().add(0, 1.0, 0);
        for (int frame = 0; frame < 3; frame++) {
            final double rot = baseAngle + frame * (2.0 * Math.PI / 3.0);
            vfx.later(frame * 2, () -> {
                if (w == null) return;
                Vector dir = new Vector(Math.cos(rot), 0, Math.sin(rot));
                for (Vector o : AbilityVfxService.arcOffsets(dir, radius, 150, 14)) {
                    w.spawnParticle(Particle.SWEEP_ATTACK, spinAt.clone().add(o.getX(), 0, o.getZ()), 1, 0, 0, 0, 0);
                }
            });
        }
        vfx.ring(center.clone().add(0, 0.15, 0), radius, Math.min(48, Math.max(16, (int) (radius * 6))),
                Color.fromRGB(200, 210, 225), 1.3f);
        vfx.playSignature(center,
                new SoundLayer(Sound.ITEM_TRIDENT_RETURN, 0.9f, 1.1f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 0.9f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.7f, 1.2f, 3));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(200, 210, 225);
    }
}
