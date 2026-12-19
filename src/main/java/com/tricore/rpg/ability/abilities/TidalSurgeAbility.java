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
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * <b>Tidal Surge</b> — the <b>Trident</b> control Tome (REDESIGN §R5, reworked into a <b>travelling wave</b>). Instead
 * of an instant frontal burst, the wielder sends a <b>wide crest of water rolling forward</b>: a wall of splashing
 * water spawns just in front of the player and advances several blocks over a fraction of a second, sweeping every foe
 * its front passes. Each swept foe is dealt damage <em>once</em> and washed forward (knocked in the wave's travel
 * direction, with a slight lift). <b>Trident-only</b> and <b>PvE-only</b> (the wave never touches a player); per-target
 * damage is hard-clamped ≤18.
 *
 * <p>The wave anchors to the cast spot (it does not follow the player) and is drawn entirely with particles — no water
 * blocks are ever placed, so nothing needs reverting. Each advance step resolves its hits inside the sanctioned
 * {@link AbilityContext#abilityBurst} window, so the synthetic damage stays Watchdog-safe.
 *
 * <p>Activation is <b>SNEAK + right-click</b> so a plain right-click leaves the vanilla trident throw untouched.
 *
 * <p>Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> the wave travels further (+distance) ·
 * <b>Masterwork</b> swept foes are briefly Slowed (the undertow).
 */
public final class TidalSurgeAbility implements Ability {

    @Override public String id() { return "tidal_surge"; }
    @Override public String displayName() { return "Tidal Surge"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.TRIDENT); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("tidal_surge.cooldown-ms", 9000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("tidal_surge.damage", 7.0), 18.0);
        final double width = ctx.cfgDouble("tidal_surge.width", 7.0);
        double distance = ctx.cfgDouble("tidal_surge.distance", 8.0);
        if (ctx.atLeast(WeaponTier.TEMPERED)) distance += 2.0;              // Tempered: the wave travels further
        final double speed = Math.max(0.2, ctx.cfgDouble("tidal_surge.speed", 1.0));
        final double knockback = ctx.cfgDouble("tidal_surge.knockback", 0.8);
        final boolean slow = ctx.atLeast(WeaponTier.MASTERWORK);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // The wave is anchored to the cast spot (it does not follow the player) and travels along the horizontal look.
        final Vector look = ctx.horizontalLook();
        final Location origin = player.getLocation().add(0, 0.2, 0);
        final double halfWidth = width / 2.0;
        final double yTolerance = 2.5;                                       // the wave is a wall: hit foes near its y
        final double finalDistance = distance;
        final int steps = Math.max(1, (int) Math.ceil(distance / speed));
        final Set<UUID> struck = new HashSet<>();                            // each foe swept only ONCE per cast

        // Advance the wave one step per tick: render the crest + sweep any newly-reached foes.
        for (int s = 1; s <= steps; s++) {
            final double front = Math.min(finalDistance, speed * s);
            vfx.later(s, () -> advance(ctx, origin, look, front, halfWidth, width, yTolerance,
                    damage, knockback, slow, struck));
        }

        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_TRIDENT_RIPTIDE_1, 0.9f, 1.0f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_SPLASH, 0.8f, 0.9f, 0),
                new SoundLayer(Sound.ENTITY_GENERIC_SPLASH, 0.7f, 1.2f, 2));
    }

    /**
     * One advance step of the wave: draw the crest at {@code front} blocks ahead of {@code origin} and sweep every
     * PvE-eligible foe the front has now reached (forward-projection ≤ {@code front}, lateral offset ≤ {@code halfWidth},
     * within {@code yTolerance} of the wave's y) that has not already been struck. Hits resolve inside one sanctioned
     * {@link AbilityContext#abilityBurst}; per-hit damage is clamped ≤18; foes are washed forward (+ a slight lift).
     */
    private void advance(AbilityContext ctx, Location origin, Vector look, double front, double halfWidth,
                         double width, double yTolerance, double damage, double knockback, boolean slow,
                         Set<UUID> struck) {
        final Player player = ctx.player();
        if (!player.isValid() || player.isDead()) return;                    // player gone → stop the wave
        final World world = origin.getWorld();
        if (world == null) return;
        final AbilityVfxService vfx = ctx.vfx();

        final Location crest = origin.clone().add(look.clone().multiply(front));
        vfx.waterCrest(crest, look, width, 2.0);

        final Vector originVec = origin.toVector();
        final double searchR = halfWidth + 1.5;
        final List<LivingEntity> hits = new ArrayList<>();
        for (Entity e : world.getNearbyEntities(crest, searchR, yTolerance + 1.5, searchR)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;                      // never a player; PvE-only
            if (!struck.add(e.getUniqueId())) continue;                      // already swept this cast
            Vector to = e.getLocation().toVector().subtract(originVec);
            if (Math.abs(to.getY()) > yTolerance) { struck.remove(e.getUniqueId()); continue; }
            to.setY(0);
            double proj = to.dot(look);                                      // forward distance along the wave path
            if (proj < -0.5 || proj > front + 0.75) { struck.remove(e.getUniqueId()); continue; }
            double lateral = to.clone().subtract(look.clone().multiply(proj)).length();
            if (lateral > halfWidth) { struck.remove(e.getUniqueId()); continue; }
            hits.add((LivingEntity) e);
        }
        if (hits.isEmpty()) return;

        ctx.abilityBurst(200, () -> {
            for (LivingEntity t : hits) {
                ctx.hit(t, damage);
                t.setVelocity(look.clone().multiply(knockback).setY(0.35)); // washed forward by the wave
                if (slow) t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1, false, true));
                vfx.impactBurst(t.getLocation().add(0, 1.0, 0), Particle.SPLASH, 6, 0.25, 0.05);
                vfx.impactBurst(t.getLocation().add(0, 1.0, 0), Particle.BUBBLE, 4, 0.20, 0.02);
            }
        });
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(70, 150, 210);
    }
}
