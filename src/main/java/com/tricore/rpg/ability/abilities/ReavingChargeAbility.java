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
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Reaving Charge</b> (R8) — the <b>AXE</b> <b>mobility</b> Tome, the axe's gap-closer. The wielder launches into a
 * forward charge (a real physics dash, not a teleport) and reaps every foe rushed through, knocking them aside. It is
 * the axe answer to Blade Rush (a sword tome), tuned heavier: a shorter, more brutal charge that shoves foes rather
 * than slipping past them.
 *
 * <p><b>PvE-only</b> — the strike lands in one sanctioned {@link AbilityContext#abilityBurst} on
 * {@link PvpPolicy#eligibleTarget} mobs only, per-hit ≤18; the dash rides {@link AbilityContext#launchGrace()} so the
 * launch is never read as flight (spine §3.0). Works on any axe.
 *
 * <p>Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> a longer charge + wider reaping corridor ·
 * <b>Masterwork</b> the shove also briefly Slows the foes reaped through.
 */
public final class ReavingChargeAbility implements Ability {

    @Override public String id() { return "reaving_charge"; }
    @Override public String displayName() { return "Reaving Charge"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.AXE); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("reaving_charge.cooldown-ms", 9000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("reaving_charge.damage", 10.0), 18.0);
        double dashPower = ctx.cfgDouble("reaving_charge.dash-power", 1.15);
        double strikeRadius = ctx.cfgDouble("reaving_charge.strike-radius", 3.0);
        if (ctx.atLeast(WeaponTier.TEMPERED)) { dashPower += 0.3; strikeRadius += 1.0; } // Tempered: longer + wider
        final boolean slow = ctx.atLeast(WeaponTier.MASTERWORK);
        final double finalStrikeR = strikeRadius;

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.launchGrace();

        final Vector look = ctx.horizontalLook();
        final Vector startVec = player.getLocation().toVector();
        final Color steel = Color.fromRGB(200, 170, 120);

        // The charge: forward with a slight lift so it clears a step and reads as a committed rush.
        player.setVelocity(look.clone().multiply(dashPower).setY(0.32));
        ctx.activated(displayName(), null, null);

        Location eye = player.getEyeLocation();
        vfx.beam(eye, eye.clone().add(look.clone().multiply(strikeRadius + 2.0)), steel, 1.3f, 0.3);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_RAVAGER_ROAR, 0.7f, 1.1f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_RIPTIDE_2, 0.6f, 1.3f, 0));

        // Afterimage trail through the charge (bounded, self-limited scheduled ticks).
        for (int i = 1; i <= 7; i++) {
            vfx.later(i, () -> {
                if (!player.isValid() || player.isDead()) return;
                Location at = player.getLocation().add(0, 1.0, 0);
                vfx.dustBurst(at, steel, 1.3f, 3, 0.15);
                vfx.impactBurst(at, Particle.CLOUD, 2, 0.1, 0.01);
            });
        }

        // The reap resolves mid-charge along the travelled path.
        vfx.later(4, () -> reap(ctx, startVec, finalStrikeR, damage, slow));
    }

    /** Reap every eligible mob in a capsule from {@code startVec} to the player's current spot — shove (and Slow). */
    private void reap(AbilityContext ctx, Vector startVec, double radius, double damage, boolean slow) {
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
                    Vector shove = t.getLocation().toVector().subtract(player.getLocation().toVector()).setY(0);
                    if (shove.lengthSquared() < 1.0e-4) shove = segDir.clone();
                    t.setVelocity(shove.normalize().multiply(0.55).setY(0.28));
                    if (slow) t.addPotionEffect(new org.bukkit.potion.PotionEffect(
                            org.bukkit.potion.PotionEffectType.SLOWNESS, 30, 0, false, true));
                    Location at = t.getLocation().add(0, 1.0, 0);
                    vfx.impactBurst(at, Particle.CRIT, 8, 0.3, 0.1);
                    vfx.impactBurst(at, Particle.SWEEP_ATTACK, 1, 0, 0);
                }
            });
        }
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 0.9f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_RIPTIDE_1, 0.6f, 1.2f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(200, 170, 120);
    }
}
