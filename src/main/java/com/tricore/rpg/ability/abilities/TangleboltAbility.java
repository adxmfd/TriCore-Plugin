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
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Set;

/**
 * <b>Tanglebolt</b> (R8) — a <b>CROSSBOW</b> <b>control</b> Tome. On a crossbow release the vanilla bolt still fires;
 * Tanglebolt drives a weighted net-bolt down the aim line and <b>ensnares</b> the foe it strikes: light damage plus a
 * deep, brief Slowness (a high amplifier ≈ a root) that stakes it in place. It is the crossbow's lockdown identity — pin
 * a runner or an elite from range — distinct from Scatterbolt's spread and Siege Bolt's raw pierce.
 *
 * <p>Resolved as a <b>hitscan</b> at cast (it does not launch its own projectile, so there is no dispatch recursion):
 * the aimed mob is found by a ray-trace and the ensnare lands in one sanctioned {@link AbilityContext#abilityBurst}
 * (spine §3.0). <b>PvE-only</b> — it only strikes/CCs {@link PvpPolicy#eligibleTarget} mobs (never a player); per-hit
 * ≤18. Gated FIRST so MULTISHOT collapses to one activation.
 *
 * <p>Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> +range &amp; a longer ensnare · <b>Masterwork</b>
 * also afflicts Mining Fatigue (a fully tangled hold).
 */
public final class TangleboltAbility implements Ability {

    @Override public String id() { return "tanglebolt"; }
    @Override public String displayName() { return "Tanglebolt"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.CROSSBOW); }
    // supportedStyles() empty → every Crossbow style.
    @Override public Trigger trigger() { return Trigger.CROSSBOW_SHOOT; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("tanglebolt.cooldown-ms", 8000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        // Gate FIRST — MULTISHOT can invoke this up to 3x per shot; one activation only.
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final boolean tempered = ctx.atLeast(WeaponTier.TEMPERED);
        final double range = ctx.cfgDouble("tanglebolt.range", 16.0) + (tempered ? 6.0 : 0.0);
        final double damage = Math.min(ctx.cfgDouble("tanglebolt.damage", 4.0), 18.0);
        final int rootTicks = ctx.cfgInt("tanglebolt.root-ticks", 60) + (tempered ? 30 : 0);
        final boolean cripple = ctx.atLeast(WeaponTier.MASTERWORK);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // Hitscan: the mob the crossbow is aimed at (ray-trace) — no launched projectile, so no dispatch recursion.
        LivingEntity target = null;
        RayTraceResult ray = player.rayTraceEntities((int) Math.ceil(range));
        if (ray != null && ray.getHitEntity() instanceof LivingEntity le && PvpPolicy.eligibleTarget(le)) {
            target = le;
        }
        final Vector look = ctx.horizontalLook();
        Location eye = player.getEyeLocation().subtract(0, 0.2, 0);
        Location end = target != null ? target.getLocation().add(0, 1.0, 0)
                : eye.clone().add(look.clone().multiply(range));

        if (target != null) {
            final LivingEntity foe = target;
            ctx.abilityBurst(300, () -> {
                ctx.hit(foe, damage);
                foe.setVelocity(new Vector(0, 0, 0));                                                        // arrest momentum
                foe.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, rootTicks, 6, false, true)); // the ensnare
                if (cripple) foe.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, rootTicks, 2, false, true));
            });
            vfx.impactBurst(end, Particle.CRIT, 10, 0.3, 0.05);
            vfx.impactBurst(end, Particle.CLOUD, 12, 0.35, 0.02);
            vfx.dustBurst(end, Color.fromRGB(220, 220, 200), 1.4f, 12, 0.3);
        }

        // A taut net-line snapping down the aim.
        vfx.beam(eye, end, Color.fromRGB(210, 210, 190), 1.0f, 0.35);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_CROSSBOW_SHOOT, 1.0f, 0.9f, 0),
                new SoundLayer(Sound.BLOCK_WOOL_PLACE, 0.8f, 0.8f, 0),
                new SoundLayer(Sound.ENTITY_SPIDER_AMBIENT, 0.5f, 0.7f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(210, 210, 190);
    }
}
