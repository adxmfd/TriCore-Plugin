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
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Shield Charge</b> (R8) — a <b>SHIELD</b> <b>mobility / engage</b> Tome. The wielder lowers the shield and barrels
 * forward (a real physics dash, not a teleport), bowling over the first foes in the path — knocking them back and
 * briefly stunning them. It is the tank's engage/peel-to gap-closer, distinct from Shield Bash's stationary single shove
 * and Bulwark's stand-your-ground stance: this one <b>closes distance</b>.
 *
 * <p><b>PvE-only</b> — only {@link PvpPolicy#eligibleTarget} mobs are struck/CC'd (never a player); the light hit lands
 * in one sanctioned {@link AbilityContext#abilityBurst} (spine §3.0), per-hit ≤18; the dash rides
 * {@link AbilityContext#launchGrace()} so it is never read as flight.
 *
 * <p>Activation is <b>SNEAK + right-click</b> (a plain right-click still raises the vanilla block). Tier improvements:
 * <b>Forged</b> −1 s cooldown · <b>Tempered</b> a longer charge + wider plow · <b>Masterwork</b> the wielder gains brief
 * Resistance during the charge.
 */
public final class ShieldChargeAbility implements Ability {

    @Override public String id() { return "shield_charge"; }
    @Override public String displayName() { return "Shield Charge"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SHIELD); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("shield_charge.cooldown-ms", 9000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("shield_charge.damage", 4.0), 18.0);
        double dashPower = ctx.cfgDouble("shield_charge.dash-power", 1.2);
        double plowRadius = ctx.cfgDouble("shield_charge.plow-radius", 2.5);
        if (ctx.atLeast(WeaponTier.TEMPERED)) { dashPower += 0.3; plowRadius += 1.0; } // Tempered: longer + wider
        final int stunTicks = ctx.cfgInt("shield_charge.stun-ticks", 30);
        final double finalPlowR = plowRadius;

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.launchGrace();
        if (ctx.atLeast(WeaponTier.MASTERWORK)) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 30, 1, false, true)); // braced charge
        }

        final Vector look = ctx.horizontalLook();
        final Vector startVec = player.getLocation().toVector();
        player.setVelocity(look.clone().multiply(dashPower).setY(0.28));
        ctx.activated(displayName(), null, null);

        final Color steel = Color.fromRGB(180, 195, 215);
        Location eye = player.getEyeLocation();
        vfx.beam(eye, eye.clone().add(look.clone().multiply(finalPlowR + 2.0)), steel, 1.4f, 0.3);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_SHIELD_BLOCK, 1.0f, 0.7f, 0),
                new SoundLayer(Sound.ENTITY_RAVAGER_STEP, 0.9f, 1.0f, 0));

        for (int i = 1; i <= 6; i++) {
            vfx.later(i, () -> {
                if (!player.isValid() || player.isDead()) return;
                vfx.dustBurst(player.getLocation().add(0, 1.0, 0), steel, 1.3f, 3, 0.15);
            });
        }

        // The plow resolves mid-charge along the travelled path.
        vfx.later(4, () -> plow(ctx, startVec, finalPlowR, damage, stunTicks));
    }

    /** Bowl over every eligible mob in a capsule from {@code startVec} to the player's current spot — knock + stun. */
    private void plow(AbilityContext ctx, Vector startVec, double radius, double damage, int stunTicks) {
        final Player player = ctx.player();
        if (!player.isValid() || player.isDead()) return;
        final AbilityVfxService vfx = ctx.vfx();
        Vector seg = player.getLocation().toVector().subtract(startVec).setY(0);
        double segLen = seg.length();
        final Vector segDir = segLen < 1.0e-6 ? ctx.horizontalLook() : seg.multiply(1.0 / segLen);
        double searchR = segLen + radius + 1.0;
        double r2 = radius * radius;

        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(searchR, radius + 2.0, searchR)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(startVec).setY(0);
            double proj = Math.max(0.0, Math.min(segLen, to.dot(segDir)));
            Vector closest = segDir.clone().multiply(proj);
            if (to.subtract(closest).lengthSquared() <= r2) targets.add((LivingEntity) e);
        }
        if (!targets.isEmpty()) {
            ctx.abilityBurst(300, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    t.setVelocity(segDir.clone().multiply(0.7).setY(0.3));                                    // knocked aside
                    t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, stunTicks, 5, false, true)); // brief stun
                    vfx.impactBurst(t.getLocation().add(0, 1.0, 0), Particle.CRIT, 8, 0.3, 0.1);
                }
            });
        }
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_IRON_GOLEM_ATTACK, 0.9f, 1.0f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.8f, 1.0f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(180, 195, 215);
    }
}
