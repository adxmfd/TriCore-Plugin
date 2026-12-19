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
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Set;

/**
 * <b>Culling Bolt</b> (R8) — a <b>CROSSBOW</b> <b>execution</b> Tome. On a crossbow release the vanilla bolt still
 * fires; Culling Bolt drives one aimed shot that hits hard on anyone but <b>much harder against the wounded</b> — a foe
 * already below a low health fraction takes a heavy finisher (still clamped to the spine §3 ≤18 ceiling). Landing the
 * kill <b>refunds</b> part of the cooldown, rewarding a marksman's tempo. It is the crossbow's precision-execute
 * identity, the ranged counterpart to the axe's Executioner's Chop.
 *
 * <p>Resolved as a <b>hitscan</b> at cast (it does not launch its own projectile, so there is no dispatch recursion):
 * the aimed mob is found by a ray-trace and the shot lands in one sanctioned {@link AbilityContext#abilityBurst}
 * (spine §3.0). <b>PvE-only</b> — only {@link PvpPolicy#eligibleTarget} mobs (never a player); per-hit ≤18. Gated FIRST
 * so MULTISHOT collapses to one activation.
 *
 * <p>Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> a higher execute threshold · <b>Masterwork</b> a
 * larger cooldown refund on a kill.
 */
public final class CullingBoltAbility implements Ability {

    @Override public String id() { return "culling_bolt"; }
    @Override public String displayName() { return "Culling Bolt"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.CROSSBOW); }
    // supportedStyles() empty → every Crossbow style.
    @Override public Trigger trigger() { return Trigger.CROSSBOW_SHOOT; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("culling_bolt.cooldown-ms", 7000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        // Gate FIRST — MULTISHOT can invoke this up to 3x per shot; one activation only.
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double range = ctx.cfgDouble("culling_bolt.range", 20.0);
        final double damage = Math.min(ctx.cfgDouble("culling_bolt.damage", 8.0), 18.0);
        final double executeDamage = Math.min(ctx.cfgDouble("culling_bolt.execute-damage", 18.0), 18.0);
        double threshold = clamp01(ctx.cfgDouble("culling_bolt.execute-threshold", 0.35));
        if (ctx.atLeast(WeaponTier.TEMPERED)) threshold = Math.min(0.6, threshold + 0.15);
        final double execThreshold = threshold;
        long refund = ctx.cfgLong("culling_bolt.kill-refund-ms", 3000);
        if (ctx.atLeast(WeaponTier.MASTERWORK)) refund += 2000;
        final long killRefund = refund;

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

        boolean execute = false;
        if (target != null) {
            final LivingEntity foe = target;
            AttributeInstance tm = foe.getAttribute(Attribute.MAX_HEALTH);
            double tMax = tm != null ? tm.getValue() : foe.getHealth();
            execute = tMax > 0 && foe.getHealth() <= tMax * execThreshold;
            final double dealt = execute ? executeDamage : damage;
            ctx.abilityBurst(300, () -> {
                ctx.hit(foe, dealt);
                if ((foe.isDead() || foe.getHealth() <= 0.0) && killRefund > 0) ctx.refund(id(), killRefund);
            });
            vfx.impactBurst(end, Particle.CRIT, execute ? 20 : 10, 0.3, 0.08);
            if (execute) vfx.impactBurst(end, Particle.SOUL_FIRE_FLAME, 12, 0.3, 0.05);
        }

        // A hard, fast tracer down the aim, redder on the cull.
        vfx.beam(eye, end, execute ? Color.fromRGB(200, 30, 30) : Color.fromRGB(120, 200, 255), 1.2f, 0.3);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_CROSSBOW_SHOOT, 1.0f, 0.7f, 0),
                new SoundLayer(execute ? Sound.ENTITY_WARDEN_SONIC_BOOM : Sound.ITEM_TRIDENT_THROW,
                        execute ? 0.6f : 0.6f, execute ? 1.4f : 0.9f, 0));
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1.0);
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(200, 30, 30);
    }
}
