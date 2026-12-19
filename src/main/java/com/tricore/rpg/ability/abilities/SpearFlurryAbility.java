package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.vfx.AbilityVfxService;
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
 * <b>Flurry of Thrusts</b> (R8) — a <b>SPEAR</b> <b>combo</b> Tome. A rapid sequence of short jabs down the line: three
 * quick thrusts land over a fraction of a second, each striking every foe on a narrow forward line for a small hit. The
 * total is respectable single-target pressure but is delivered as a rhythm of small hits (great feel + floating numbers)
 * rather than one big number — the spear's fencing identity, distinct from Impaler's single heavy thrust.
 *
 * <p><b>PvE-only</b> — every jab strikes only {@link PvpPolicy#eligibleTarget} mobs (never a player); <b>each</b> jab
 * deals its damage inside its own sanctioned {@link AbilityContext#abilityBurst} (spine §3.0); per-hit ≤18. Works on
 * any spear.
 *
 * <p>Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> +1 block reach · <b>Masterwork</b> a fourth,
 * final jab.
 */
public final class SpearFlurryAbility implements Ability {

    @Override public String id() { return "spear_flurry"; }
    @Override public String displayName() { return "Flurry of Thrusts"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SPEAR); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("spear_flurry.cooldown-ms", 8000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("spear_flurry.damage-per-jab", 4.0), 18.0);
        final double range = ctx.cfgDouble("spear_flurry.range", 5.0) + (ctx.atLeast(WeaponTier.TEMPERED) ? 1.0 : 0.0);
        final double width = ctx.cfgDouble("spear_flurry.width", 1.0);
        int jabs = Math.max(1, ctx.cfgInt("spear_flurry.jabs", 3)) + (ctx.atLeast(WeaponTier.MASTERWORK) ? 1 : 0);
        int interval = (int) Math.max(1, ctx.cfgLong("spear_flurry.jab-interval-ticks", 4));

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        for (int i = 0; i < jabs; i++) {
            final int index = i;
            vfx.later(i * interval, () -> {
                if (!player.isValid() || player.isDead()) return;
                jab(ctx, range, width, damage, index);
            });
        }
    }

    /** One jab: strike every eligible foe on a narrow forward line in a single window, then draw the thrust. */
    private void jab(AbilityContext ctx, double range, double width, double damage, int index) {
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final Vector look = ctx.horizontalLook();
        final Vector origin = player.getLocation().toVector();
        double w2 = width * width;
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(origin).setY(0);
            double proj = to.dot(look);
            if (proj < 0 || proj > range) continue;
            double perp2 = to.lengthSquared() - proj * proj;
            if (perp2 <= w2) targets.add((LivingEntity) e);
        }
        if (!targets.isEmpty()) {
            ctx.abilityBurst(200, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    vfx.impactBurst(t.getLocation().add(0, 1.0, 0), Particle.CRIT, 4, 0.2, 0.05);
                }
            });
        }
        // A short steel thrust, alternating a touch off-centre so the flurry reads as a rhythm of jabs.
        Location eye = player.getEyeLocation().subtract(0, 0.2, 0);
        Vector off = new Vector(-look.getZ(), 0, look.getX()).multiply(index % 2 == 0 ? 0.15 : -0.15);
        Location end = eye.clone().add(off).add(look.clone().multiply(range * 0.7));
        vfx.beam(eye.clone().add(off), end, Color.fromRGB(200, 210, 225), 0.9f, 0.4);
        vfx.impactBurst(end, Particle.SWEEP_ATTACK, 1, 0, 0);
        ctx.cue(Sound.ITEM_TRIDENT_THROW, 1.3f + index * 0.08f);
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(200, 210, 225);
    }
}
