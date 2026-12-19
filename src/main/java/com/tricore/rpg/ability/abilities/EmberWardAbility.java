package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.vfx.AbilityVfxService;
import com.tricore.rpg.vfx.AbilityVfxService.SoundLayer;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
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
 * <b>Ember Ward</b> (canon {@code tome_warlord}, the Ashen Warlord <b>SIGNATURE</b> Tome — tomes.md §6) — a <b>MACE</b>
 * Tome. On a genuine falling <b>smash</b> ({@link Ability.Trigger#MACE_SMASH}) the Tank erupts a retaliation aura: over
 * several ticks it pulses ember damage to surrounding mobs while warding the wielder with brief Resistance. Each pulse is
 * scheduled with {@link AbilityVfxService#later} and deals its damage inside its <b>own</b> sanctioned window (spine
 * §3.0). <b>PvE-only</b> for the pulses (targets filtered through {@link PvpPolicy#eligibleTarget}); the Resistance is a
 * pure self-buff and never touches another player.
 *
 * <p>Tier improvements (tomes.md §6, adapted to the built engine — there is no threat system, so Forged deepens the
 * retaliation instead): <b>Forged</b> +1 pulse · <b>Tempered</b> +1 block ember radius · <b>Masterwork</b> a lingering
 * ember zone (extra singeing pulses that also set foes alight + Weakness).
 */
public final class EmberWardAbility implements Ability {

    @Override public String id() { return "ember_ward"; }
    @Override public String displayName() { return "Ember Ward"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.MACE); }
    @Override public Trigger trigger() { return Trigger.MACE_SMASH; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("ember_ward.cooldown-ms", 12000);
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double pulseDamage = Math.min(ctx.cfgDouble("ember_ward.pulse-damage", 3.0), 18.0);
        double radius = ctx.cfgDouble("ember_ward.radius", 4.5);
        int pulses = Math.max(1, ctx.cfgInt("ember_ward.pulses", 4));
        final int interval = (int) Math.max(1, ctx.cfgLong("ember_ward.pulse-interval-ticks", 15));
        final int resistanceTicks = (int) Math.max(1, ctx.cfgLong("ember_ward.resistance-ticks", 80));

        if (ctx.atLeast(WeaponTier.FORGED)) pulses += 1;                 // Forged: +1 retaliation pulse
        if (ctx.atLeast(WeaponTier.TEMPERED)) radius += 1.0;            // Tempered: +1 block ember radius
        final boolean lingering = ctx.atLeast(WeaponTier.MASTERWORK);   // Masterwork: a lingering singeing ember zone
        final int firstLingering = pulses;                              // index at which the lingering singe pulses begin
        final int totalPulses = pulses + (lingering ? 2 : 0);
        final double r = Math.min(9.0, radius);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // Ward the wielder (self-buff only — never affects another player).
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, resistanceTicks, 0, false, true));

        // Eruption cue, then the retaliation pulses spread over time.
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_FIRECHARGE_USE, 1.0f, 0.7f, 0),
                new SoundLayer(Sound.ENTITY_BLAZE_SHOOT, 0.8f, 0.8f, 0));

        for (int i = 0; i < totalPulses; i++) {
            final boolean singe = i >= firstLingering; // Masterwork lingering-zone pulses also set alight + Weakness
            vfx.later(i * interval, () -> {
                if (!player.isValid() || player.isDead()) return;
                emberPulse(ctx, r, pulseDamage, singe);
            });
        }
    }

    /** One ember pulse: damage every mob in range inside its own sanctioned window, then draw the ember ring. */
    private void emberPulse(AbilityContext ctx, double radius, double damage, boolean singe) {
        Player player = ctx.player();
        Location center = player.getLocation();
        double r2 = radius * radius;
        Vector origin = center.toVector();
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            if (e.getLocation().toVector().subtract(origin).lengthSquared() <= r2) targets.add((LivingEntity) e);
        }
        if (!targets.isEmpty()) {
            ctx.abilityBurst(300, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    t.setFireTicks(Math.max(t.getFireTicks(), singe ? 40 : 20)); // ember scorch (PvE-only mobs)
                    if (singe) t.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 40, 0, false, true));
                }
            });
        }

        // A ring of embers around the tank + a soft crackle.
        AbilityVfxService vfx = ctx.vfx();
        Location ring = center.clone().add(0, 0.4, 0);
        for (Vector o : AbilityVfxService.ringOffsets(radius * 0.9, 18)) {
            Location at = ring.clone().add(o);
            at.getWorld().spawnParticle(Particle.FLAME, at, 2, 0.05, 0.1, 0.05, 0.01);
            at.getWorld().spawnParticle(Particle.SMALL_FLAME, at, 1, 0.05, 0.05, 0.05, 0.01);
        }
        vfx.impactBurst(center.clone().add(0, 0.3, 0), Particle.LAVA, singe ? 8 : 4, radius * 0.4, 0.0);
        vfx.playSignature(center, new SoundLayer(Sound.BLOCK_FIRE_AMBIENT, 0.9f, singe ? 0.6f : 1.0f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(255, 122, 46);
    }
}
