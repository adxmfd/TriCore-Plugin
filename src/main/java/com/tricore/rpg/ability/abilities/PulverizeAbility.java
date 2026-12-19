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
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Set;

/**
 * <b>Pulverize</b> (R8) — a <b>MACE</b> single-target <b>burst</b> Tome that does <b>not</b> require falling. A heavy
 * overhead crush on the foe you face for big single-target damage and a brief stun — the mace's on-demand nuke for a
 * priority target when you can't line up a smash. It complements the mace's on-smash Tomes (Seismic/Ember/Guardian):
 * pair Pulverize (right-click) with one of those (on-smash) and the mace covers both openers.
 *
 * <p><b>PvE-only</b> — it only strikes/CCs {@link PvpPolicy#eligibleTarget} mobs (never a player); the hit lands in one
 * sanctioned {@link AbilityContext#abilityBurst} (spine §3.0); per-hit ≤18. Works on any mace.
 *
 * <p>Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> +damage · <b>Masterwork</b> a longer, deeper
 * stun (≈ a brief root).
 */
public final class PulverizeAbility implements Ability {

    @Override public String id() { return "pulverize"; }
    @Override public String displayName() { return "Pulverize"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.MACE); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("pulverize.cooldown-ms", 8000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double range = ctx.cfgDouble("pulverize.range", 3.5);

        LivingEntity target = aimedMob(player, range);
        if (target == null) target = frontMob(player, range);
        if (target == null) {
            ctx.denied("No foe to pulverize.");
            return; // no cooldown burned when nothing is in front
        }
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        double damage = Math.min(ctx.cfgDouble("pulverize.damage", 12.0), 18.0);
        if (ctx.atLeast(WeaponTier.TEMPERED)) damage = Math.min(18.0, damage + 3.0); // Tempered: +damage
        final double dmg = damage;
        final int stunTicks = ctx.cfgInt("pulverize.stun-ticks", 30) + (ctx.atLeast(WeaponTier.MASTERWORK) ? 30 : 0);
        final int stunAmp = ctx.atLeast(WeaponTier.MASTERWORK) ? 5 : 3;

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        final LivingEntity foe = target;
        ctx.abilityBurst(300, () -> {
            ctx.hit(foe, dmg);
            foe.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, stunTicks, stunAmp, false, true)); // the stun
        });

        // A driven overhead crush: a column, an impact ring, and a bone-crack boom.
        Location impact = foe.getLocation().add(0, 1.0, 0);
        vfx.column(impact.clone().add(0, 1.0, 0), 1.8, 6, Particle.CRIT);
        vfx.impactBurst(impact, Particle.CRIT, 20, 0.35, 0.12);
        vfx.impactBurst(impact, Particle.EXPLOSION, 1, 0, 0);
        vfx.dustBurst(impact, Color.fromRGB(150, 120, 90), 1.6f, 18, 0.3);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.9f, 0.6f, 0),
                new SoundLayer(Sound.ENTITY_IRON_GOLEM_ATTACK, 0.9f, 0.8f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.8f, 0.9f, 0));
    }

    /** The eligible mob the player is directly aiming at within {@code range}, or null. */
    private static LivingEntity aimedMob(Player player, double range) {
        RayTraceResult ray = player.rayTraceEntities((int) Math.ceil(range));
        if (ray != null && ray.getHitEntity() instanceof LivingEntity le && PvpPolicy.eligibleTarget(le)) {
            return le;
        }
        return null;
    }

    /** The nearest eligible mob in a narrow frontal line within {@code range} (fallback when the ray misses). */
    private static LivingEntity frontMob(Player player, double range) {
        Vector look = player.getEyeLocation().getDirection().setY(0);
        if (look.lengthSquared() < 1.0e-6) return null;
        look.normalize();
        Vector origin = player.getLocation().toVector();
        LivingEntity best = null;
        double bestProj = Double.MAX_VALUE;
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(origin).setY(0);
            double proj = to.dot(look);
            if (proj <= 0 || proj > range) continue;
            double perp2 = to.lengthSquared() - proj * proj;
            if (perp2 > 1.5 * 1.5) continue;                    // narrow forward line
            if (proj < bestProj) { bestProj = proj; best = (LivingEntity) e; }
        }
        return best;
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(150, 120, 90);
    }
}
