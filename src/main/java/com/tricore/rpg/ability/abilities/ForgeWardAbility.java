package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.vfx.AbilityVfxService;
import com.tricore.rpg.vfx.AbilityVfxService.SoundLayer;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Forge Ward</b> — the baked mechanic of the <b>Emberwarden's Bulwark</b> Boss Unique
 * ({@code bossunique_emberwarden}, canon {@code boss-uniques.md} §3.3). A boss-tier guard stance: the wielder gains
 * strong self <b>Resistance</b> + <b>Absorption</b>, <b>seizes nearby mobs' aggro</b> (threat pull), and erupts a
 * periodic <b>ember retaliation pulse</b> that damages surrounding mobs over the stance's duration. The player-sized
 * echo of the Ashen Warlord's forge aegis — a distinctly heavier, longer version of {@link BulwarkAbility} /
 * {@link EmberWardAbility}, combining a tank stance with an ongoing retaliation aura.
 *
 * <p>Activation is <b>SNEAK + right-click</b> so a plain right-click still raises the vanilla shield block (the
 * dispatcher only cancels the interaction while sneaking). The self-buffs land on the player only; the threat pull and
 * every ember pulse are <b>PvE-only</b> ({@link PvpPolicy#eligibleTarget}), each pulse dealing its damage inside its
 * <b>own</b> sanctioned {@link AbilityContext#abilityBurst} (spine §3.0). Boss Uniques are <b>not tiered</b> — no
 * Forged/Tempered/Masterwork branching here.
 *
 * <p>The Bulwark is minted on a {@code SHIELD} carrying its own
 * {@link com.tricore.rpg.style.WeaponStyle#EMBERWARDEN_BULWARK} style (R8). Shields have no attack attributes, so that
 * style is a defensive identity only — this baked stance <b>is</b> the boss-tier power. Each ember pulse is a fixed
 * config amount clamped ≤18 (spine §3), independent of enchants/crits (a shield has none of the melee kind anyway).
 */
public final class ForgeWardAbility implements Ability {

    @Override public String id() { return "forge_ward"; }
    @Override public String displayName() { return "Forge Ward"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SHIELD); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("forge_ward.cooldown-ms", 30000);
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();

        int duration = Math.max(20, ctx.cfgInt("forge_ward.duration-ticks", 120));
        int resistanceAmp = Math.min(3, Math.max(0, ctx.cfgInt("forge_ward.resistance-amp", 2)));
        double hearts = ctx.cfgDouble("forge_ward.absorption-hearts", 6.0);
        // Absorption grants 4 HP (= 2 hearts) per level, so amplifier = round(hearts/2) − 1.
        int absorptionAmp = Math.max(0, (int) Math.round(hearts / 2.0) - 1);
        double radius = ctx.cfgDouble("forge_ward.radius", 5.0);
        final double pulseDamage = Math.min(ctx.cfgDouble("forge_ward.pulse-damage", 4.0), 18.0);
        int pulses = Math.max(1, ctx.cfgInt("forge_ward.pulses", 5));
        final int interval = (int) Math.max(1, ctx.cfgLong("forge_ward.pulse-interval-ticks", 20));
        final double r = Math.min(9.0, radius);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // Strong self stance (self-buffs only — never touch another player).
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, duration, resistanceAmp, false, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, duration, absorptionAmp, false, true));

        // Initial threat pull + a guard-ring cue.
        threatPulse(player, r);
        vfx.ring(player.getLocation().add(0, 0.2, 0), r, 30, Color.fromRGB(255, 122, 46), 1.6f); // ember-orange #FF7A2E
        vfx.dustBurst(player.getLocation().add(0, 1.0, 0), Color.fromRGB(255, 150, 70), 1.5f, 24, 0.5);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_SHIELD_BLOCK, 1.0f, 0.7f, 0),
                new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.6f, 0.8f, 0),
                new SoundLayer(Sound.ITEM_FIRECHARGE_USE, 0.9f, 0.7f, 1));

        // Periodic ember retaliation pulses over the stance — each in its OWN sanctioned window (spine §3.0).
        for (int i = 0; i < pulses; i++) {
            vfx.later(i * interval, () -> {
                if (!player.isValid() || player.isDead()) return;
                emberPulse(ctx, r, pulseDamage);
            });
        }
    }

    /** Pull nearby mobs' aggro to the tank (PvE-only, no damage). */
    private static void threatPulse(Player player, double radius) {
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            if (e instanceof Mob mob) mob.setTarget(player);
        }
    }

    /** One ember pulse: damage every mob in range inside its own window + re-pull threat, then draw the ember ring. */
    private void emberPulse(AbilityContext ctx, double radius, double damage) {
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
                    t.setFireTicks(Math.max(t.getFireTicks(), 30)); // ember scorch (PvE-only mobs)
                    if (t instanceof Mob mob) mob.setTarget(player); // hold threat on the tank
                }
            });
        }

        // A ring of embers around the tank + a soft crackle.
        AbilityVfxService vfx = ctx.vfx();
        Location ring = center.clone().add(0, 0.4, 0);
        for (Vector o : AbilityVfxService.ringOffsets(radius * 0.9, 20)) {
            Location at = ring.clone().add(o);
            at.getWorld().spawnParticle(Particle.FLAME, at, 2, 0.05, 0.1, 0.05, 0.01);
            at.getWorld().spawnParticle(Particle.SMALL_FLAME, at, 1, 0.05, 0.05, 0.05, 0.01);
        }
        vfx.impactBurst(center.clone().add(0, 0.3, 0), Particle.LAVA, 6, radius * 0.4, 0.0);
        vfx.playSignature(center, new SoundLayer(Sound.BLOCK_FIRE_AMBIENT, 0.9f, 0.8f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(255, 122, 46);
    }
}
