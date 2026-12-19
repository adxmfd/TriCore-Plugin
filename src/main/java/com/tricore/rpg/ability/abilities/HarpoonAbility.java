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
 * <b>Harpoon</b> (R8) — a <b>TRIDENT</b> <b>utility / combo</b> Tome. Hurl a barbed line at the foe you face and <b>reel
 * it in</b> — the struck mob is yanked toward the wielder and takes a light hit. It is the trident's reposition tool:
 * pull a ranged nuisance into melee, drag a straggler back to the pack, or set up a follow-up. Distinct from Skewer
 * (which strikes a whole line) and Tidal Surge (which pushes foes away) — Harpoon <b>brings one to you</b>.
 *
 * <p>Resolved as a hitscan (ray-trace) at cast — it launches no projectile, so there is no dispatch interaction. The
 * light hit lands in one sanctioned {@link AbilityContext#abilityBurst} (spine §3.0). <b>PvE-only</b> — only
 * {@link PvpPolicy#eligibleTarget} mobs (never a player); per-hit ≤18.
 *
 * <p>Activation is <b>SNEAK + right-click</b> (a plain right-click still throws the trident). Tier improvements:
 * <b>Forged</b> −1 s cooldown · <b>Tempered</b> +range · <b>Masterwork</b> the reeled foe is briefly Slowed on arrival.
 */
public final class HarpoonAbility implements Ability {

    @Override public String id() { return "harpoon"; }
    @Override public String displayName() { return "Harpoon"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.TRIDENT); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("harpoon.cooldown-ms", 7000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double range = ctx.cfgDouble("harpoon.range", 14.0) + (ctx.atLeast(WeaponTier.TEMPERED) ? 4.0 : 0.0);

        // Hitscan: the mob the trident is aimed at.
        LivingEntity target = null;
        RayTraceResult ray = player.rayTraceEntities((int) Math.ceil(range));
        if (ray != null && ray.getHitEntity() instanceof LivingEntity le && PvpPolicy.eligibleTarget(le)) {
            target = le;
        }
        if (target == null) {
            ctx.denied("No foe to harpoon.");
            return; // no cooldown burned when nothing is hooked
        }
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final double damage = Math.min(ctx.cfgDouble("harpoon.damage", 5.0), 18.0);
        final double pull = ctx.cfgDouble("harpoon.pull-power", 1.1);
        final boolean slow = ctx.atLeast(WeaponTier.MASTERWORK);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        final LivingEntity foe = target;
        final Vector pullTo = player.getLocation().toVector();
        ctx.abilityBurst(300, () -> {
            ctx.hit(foe, damage);
            Vector v = pullTo.clone().subtract(foe.getLocation().toVector()).setY(0);
            if (v.lengthSquared() > 1.0e-4) foe.setVelocity(v.normalize().multiply(pull).setY(0.25)); // reel in
            if (slow) foe.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 1, false, true));
        });

        // A barbed aqua line snapping from the trident to the hooked foe.
        Location eye = player.getEyeLocation().subtract(0, 0.2, 0);
        Location hooked = foe.getLocation().add(0, 1.0, 0);
        vfx.beam(eye, hooked, Color.fromRGB(120, 200, 220), 1.1f, 0.3);
        vfx.impactBurst(hooked, Particle.SPLASH, 8, 0.25, 0.05);
        vfx.impactBurst(hooked, Particle.CRIT, 6, 0.2, 0.05);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_TRIDENT_RETURN, 0.9f, 1.0f, 0),
                new SoundLayer(Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 0.9f, 0.8f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_HIT, 0.6f, 1.2f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(120, 200, 220);
    }
}
