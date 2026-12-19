package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.style.WeaponStyle;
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
 * <b>Blade Rush</b> — a general-Sword mobility+damage Tome (canon {@code tomes.md} §2.1; this is the surviving
 * {@code tome_bladerush} — the Dagger-only {@link ShadowstepAbility} teleport is unchanged). The wielder <b>dashes
 * forward</b> (a real physics launch, not a teleport) and <b>cuts every foe rushed through</b>, resolving the strike
 * mid-dash along the travelled path. Distinct from Shadowstep: no blink, no rear-arc homing — a committed forward
 * charge that plays on any Sword style.
 *
 * <p><b>PvE-only</b> — the strike lands in one sanctioned {@code abilityBurst}, only on {@link PvpPolicy#eligibleTarget}
 * mobs, per-hit ≤18. The dash calls {@link AbilityContext#launchGrace()} so the launch is never read as flight by
 * Watchdog (spine §3.0). Attaches to <b>any Sword style</b>.
 *
 * <p>Tier improvements (in-band, PvE-only): <b>Forged</b> −1 s cooldown · <b>Tempered</b> a longer dash + a wider
 * strike corridor · <b>Masterwork</b> a decisive second follow-up strike as the wielder plants their feet at landing.
 */
public final class BladeRushAbility implements Ability {

    @Override public String id() { return "blade_rush"; }
    @Override public String displayName() { return "Blade Rush"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    @Override public Set<WeaponStyle> supportedStyles() { return Set.of(); } // every sword style
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("blade_rush.cooldown-ms", 8000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("blade_rush.damage", 10.0), 18.0);
        double dashPower = ctx.cfgDouble("blade_rush.dash-power", 1.2);
        double strikeRadius = ctx.cfgDouble("blade_rush.strike-radius", 3.0);
        if (ctx.atLeast(WeaponTier.TEMPERED)) { dashPower += 0.3; strikeRadius += 1.0; } // Tempered: longer + wider
        final boolean masterwork = ctx.atLeast(WeaponTier.MASTERWORK);
        final double finalStrikeR = strikeRadius;

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.launchGrace();

        final Vector look = ctx.horizontalLook();
        final Vector startVec = player.getLocation().toVector();
        final Color streak = Color.fromRGB(200, 225, 255);

        // The dash: forward along the horizontal look with a slight lift, so it clears a step and reads as a charge.
        Vector vel = look.clone().multiply(dashPower);
        vel.setY(0.35);
        player.setVelocity(vel);
        ctx.activated(displayName(), null, null);

        // Launch spectacle: a forward steel streak the dash rides through + a wind-up whoosh.
        Location eye = player.getEyeLocation();
        vfx.beam(eye, eye.clone().add(look.clone().multiply(strikeRadius + 2.0)), streak, 1.2f, 0.3);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_BREEZE_SHOOT, 0.9f, 1.2f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_RIPTIDE_2, 0.7f, 1.5f, 0));

        // Afterimage: a coloured trail that follows the player through the dash (bounded, self-limited scheduled ticks).
        for (int i = 1; i <= 7; i++) {
            vfx.later(i, () -> {
                if (!player.isValid() || player.isDead()) return;
                Location at = player.getLocation().add(0, 1.0, 0);
                vfx.dustBurst(at, streak, 1.3f, 3, 0.15);
                vfx.impactBurst(at, Particle.CLOUD, 2, 0.1, 0.01);
            });
        }

        // The strike resolves mid-dash: a capsule along start → current landing, so you cut every foe rushed THROUGH.
        vfx.later(4, () -> strike(ctx, startVec, finalStrikeR, damage));
        // Masterwork: a decisive second follow-up strike centred where the wielder plants their feet.
        if (masterwork) vfx.later(9, () -> strike(ctx, player.getLocation().toVector(), finalStrikeR, damage));
    }

    /**
     * Deal the dash damage to every eligible mob inside a capsule of {@code radius} running from {@code startVec} to
     * the player's <b>current</b> location — the path actually travelled. One sanctioned window; per-hit clamped ≤18.
     */
    private void strike(AbilityContext ctx, Vector startVec, double radius, double damage) {
        final Player player = ctx.player();
        if (!player.isValid() || player.isDead()) return;
        final AbilityVfxService vfx = ctx.vfx();
        Vector seg = player.getLocation().toVector().subtract(startVec).setY(0);
        double segLen = seg.length();
        Vector segDir = segLen < 1.0e-6 ? ctx.horizontalLook() : seg.multiply(1.0 / segLen);
        double searchR = segLen + radius + 1.0;
        double r2 = radius * radius;

        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(searchR, radius + 2.0, searchR)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(startVec).setY(0); // relative to the dash start
            double proj = Math.max(0.0, Math.min(segLen, to.dot(segDir)));    // clamp onto the segment (capsule)
            Vector closest = segDir.clone().multiply(proj);
            if (to.subtract(closest).lengthSquared() <= r2) targets.add((LivingEntity) e);
        }
        if (!targets.isEmpty()) {
            ctx.abilityBurst(300, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, Math.min(damage, 18.0));
                    Location at = t.getLocation().add(0, 1.0, 0);
                    vfx.impactBurst(at, Particle.CRIT, 8, 0.3, 0.1);
                    vfx.impactBurst(at, Particle.SWEEP_ATTACK, 1, 0, 0);
                }
            });
        }
        Location land = player.getLocation().add(0, 1.0, 0);
        vfx.impactBurst(land, Particle.CLOUD, 12, 0.4, 0.05);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 1.1f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_RIPTIDE_1, 0.6f, 1.4f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(200, 225, 255);
    }
}
