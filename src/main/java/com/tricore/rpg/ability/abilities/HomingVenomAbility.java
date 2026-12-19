package com.tricore.rpg.ability.abilities;

import com.tricore.item.ItemKeys;
import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.vfx.AbilityVfxService;
import com.tricore.rpg.vfx.AbilityVfxService.SoundLayer;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Color;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Homing Venom</b> — the baked mechanic of the <b>Broodmother's Sting</b> Boss Unique
 * ({@code bossunique_broodmother}, canon {@code boss-uniques.md} §3.2). On a fully-drawn release the bow's normal
 * (vanilla) arrow still fires and works in PvP; Homing Venom <b>adds</b> a swarm of venom shards that <b>lightly
 * home</b> toward nearby mobs and, on impact, stack <b>Poison</b> (PvE). Each shard is a plain {@link Arrow} tagged
 * with this ability's id + a {@code venom_ticks} rider, so the shared {@code RpgDamageListener} sets its per-shot
 * damage, cancels it vs players, and applies the stacking Poison — this ability builds no poison/damage logic of its
 * own. The player-sized echo of the Broodmother's venom.
 *
 * <p><b>Anti-cheat SAFE:</b> the shards are untracked projectiles; the long cooldown is the rate limiter. The light
 * homing is a bounded, self-rescheduling steer loop on the shared VFX scheduler (no per-guard schedulers, no global
 * scans — each shard does one small nearby-entity query per tick, for a capped number of ticks). A Boss Unique is
 * <b>not tiered</b>, so there is no tier branching here.
 *
 * <p>The Sting is minted on a {@code BOW} carrying its own
 * {@link com.tricore.rpg.style.WeaponStyle#BROODMOTHER_STING} style (R8). Bows have no melee attributes, so that style
 * is identity-only — this baked swarm <b>is</b> the boss-tier power. The per-shard damage is set + hard-clamped ≤18 by
 * {@code RpgDamageListener} (Power/crit are overwritten), so it is enchant/crit-independent by design.
 */
public final class HomingVenomAbility implements Ability {

    private static final double ARROW_SPEED = 2.6;

    private final ItemKeys keys;

    public HomingVenomAbility(ItemKeys keys) {
        this.keys = keys;
    }

    @Override public String id() { return "homing_venom"; }
    @Override public String displayName() { return "Broodmother's Swarm"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.BOW); }
    // supportedStyles() empty → every BOW style.
    @Override public Trigger trigger() { return Trigger.BOW_FULL_DRAW; }

    @Override
    public void run(AbilityContext ctx) {
        final Player p = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();

        int shards = Math.max(1, ctx.cfgInt("homing_venom.shards", 5));
        double spread = ctx.cfgDouble("homing_venom.spread-degrees", 22.0);
        double speed = ctx.cfgDouble("homing_venom.arrow-speed", ARROW_SPEED);
        double baseDamage = Math.min(ctx.cfgDouble("homing_venom.arrow-damage", 7.0), 18.0);
        int venomTicks = Math.max(1, ctx.cfgInt("homing_venom.venom-ticks", 100));
        long cooldownMs = ctx.cfgLong("homing_venom.cooldown-ms", 45000);

        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }

        final double homeRadius = ctx.cfgDouble("homing_venom.home-radius", 8.0);
        final double turnRate = clamp01(ctx.cfgDouble("homing_venom.turn-rate", 0.35));
        final int homeTicks = Math.max(1, ctx.cfgInt("homing_venom.home-ticks", 40));

        Color tracer = Color.fromRGB(123, 214, 75); // venom-green #7BD64B
        Vector base = p.getEyeLocation().getDirection().normalize();
        List<Arrow> swarm = new ArrayList<>();
        for (int i = 1; i <= shards; i++) {
            double step = Math.toRadians(spread) * ((i + 1) / 2);
            double angle = (i % 2 == 0) ? step : -step;
            Vector dir = rotateYaw(base, angle).multiply(speed);

            Arrow arrow = p.launchProjectile(Arrow.class, dir); // shooter = the player
            arrow.setCritical(false);
            arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            arrow.setDamage(baseDamage); // fallback; RpgDamageListener sets the exact per-shot amount on hit
            // Tag as an RPG ability arrow (damage + PvE-only) AND with the venom rider (stacking Poison on a mob).
            arrow.getPersistentDataContainer().set(keys.abilityId, PersistentDataType.STRING, id());
            arrow.getPersistentDataContainer().set(keys.data("venom_ticks"), PersistentDataType.INTEGER, venomTicks);
            vfx.projectileTrail(arrow, tracer, 1.1f, 60); // visible trajectory
            swarm.add(arrow);
        }

        // Light homing: bounded, self-rescheduling steer loop (no new plugin fields; reuses the VFX scheduler).
        steer(vfx, swarm, homeRadius, turnRate, homeTicks);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);
        vfx.dustBurst(p.getEyeLocation(), tracer, 1.3f, 14, 0.35); // a broad venom "loose" cloud at the bow
        vfx.playSignature(p.getLocation(),
                new SoundLayer(Sound.ENTITY_SPIDER_AMBIENT, 0.9f, 0.7f, 0),
                new SoundLayer(Sound.ITEM_CROSSBOW_SHOOT, 1.0f, 0.6f, 0),
                new SoundLayer(Sound.ENTITY_ARROW_SHOOT, 1.0f, 0.9f, 0));
    }

    /** One pass of light homing across the live shards, then reschedule for {@code ticksLeft-1} on the VFX scheduler. */
    private void steer(AbilityVfxService vfx, List<Arrow> arrows, double homeRadius, double turnRate, int ticksLeft) {
        if (ticksLeft <= 0) return;
        boolean anyAlive = false;
        for (Arrow a : arrows) {
            if (a == null || !a.isValid() || a.isDead() || a.isInBlock() || a.isOnGround()) continue;
            anyAlive = true;
            LivingEntity target = nearestMob(a, homeRadius);
            if (target == null) continue;
            Vector vel = a.getVelocity();
            double curSpeed = vel.length();
            if (curSpeed < 1.0e-3) continue;
            Vector cur = vel.multiply(1.0 / curSpeed);
            Vector desired = target.getEyeLocation().toVector().subtract(a.getLocation().toVector());
            if (desired.lengthSquared() < 1.0e-6) continue;
            desired.normalize();
            // Lerp the flight direction lightly toward the target, preserving current speed (a nudge, not a lock-on).
            Vector newDir = cur.multiply(1.0 - turnRate).add(desired.multiply(turnRate));
            if (newDir.lengthSquared() < 1.0e-6) continue;
            a.setVelocity(newDir.normalize().multiply(curSpeed));
        }
        if (anyAlive) vfx.later(1, () -> steer(vfx, arrows, homeRadius, turnRate, ticksLeft - 1));
    }

    /** The nearest eligible (PvE) mob within {@code radius} of the shard — one bounded nearby query, no global scan. */
    private static LivingEntity nearestMob(Arrow a, double radius) {
        LivingEntity best = null;
        double bestD2 = Double.MAX_VALUE;
        Vector at = a.getLocation().toVector();
        for (Entity e : a.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            double d2 = e.getLocation().toVector().subtract(at).lengthSquared();
            if (d2 < bestD2) {
                bestD2 = d2;
                best = (LivingEntity) e;
            }
        }
        return best;
    }

    /** Rotate a vector about the Y axis by {@code a} radians (fan the swarm horizontally). */
    private static Vector rotateYaw(Vector v, double a) {
        double cos = Math.cos(a);
        double sin = Math.sin(a);
        double x = v.getX() * cos - v.getZ() * sin;
        double z = v.getX() * sin + v.getZ() * cos;
        return new Vector(x, v.getY(), z);
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1.0);
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(123, 214, 75);
    }
}
