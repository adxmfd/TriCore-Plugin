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
 * <b>Tidal Dash</b> (R8) — a <b>TRIDENT</b> <b>mobility</b> Tome that works <b>anywhere</b> (not water-gated like the
 * vanilla Riptide enchant). The wielder surges forward on a wave of water — a real physics dash (not a teleport) — and
 * foes caught in the wake are washed with a brief Slow. It gives the trident a reliable, on-demand gap-closer/escape
 * that Riptide (which needs rain or water) can't, and it never reproduces Riptide's launch behaviour.
 *
 * <p>The dash rides {@link AbilityContext#launchGrace()} so the airtime is never read as flight (spine §3.0). Any Slow
 * on foes in the wake is <b>PvE-only</b> ({@link PvpPolicy#eligibleTarget} — never a player) and deals <b>no</b>
 * damage, so no ability burst is opened.
 *
 * <p>Activation is <b>SNEAK + right-click</b> (a plain right-click still throws the trident). Tier improvements:
 * <b>Forged</b> −1 s cooldown · <b>Tempered</b> a longer surge · <b>Masterwork</b> grants a brief Dolphin's-Grace-style
 * water speed after landing.
 */
public final class TidalDashAbility implements Ability {

    @Override public String id() { return "tidal_dash"; }
    @Override public String displayName() { return "Tidal Dash"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.TRIDENT); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("tidal_dash.cooldown-ms", 8000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        double power = ctx.cfgDouble("tidal_dash.dash-power", 1.3) + (ctx.atLeast(WeaponTier.TEMPERED) ? 0.35 : 0.0);
        final boolean grace = ctx.atLeast(WeaponTier.MASTERWORK);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.launchGrace();

        final Vector look = ctx.horizontalLook();
        player.setVelocity(look.clone().multiply(power).setY(0.28));
        ctx.activated(displayName(), null, null);
        if (grace) player.addPotionEffect(new PotionEffect(PotionEffectType.DOLPHINS_GRACE, 80, 0, false, true));

        // Wash foes in the immediate wake with a brief Slow (PvE-only, no damage).
        double wake = 3.0;
        double wake2 = wake * wake;
        Vector origin = player.getLocation().toVector();
        List<LivingEntity> wet = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(wake, wake, wake)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            if (e.getLocation().toVector().subtract(origin).lengthSquared() <= wake2) wet.add((LivingEntity) e);
        }
        for (LivingEntity t : wet) {
            t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 25, 0, false, true));
        }

        // A spray of water riding the surge + a splashing whoosh.
        Location at = player.getLocation().add(0, 0.4, 0);
        vfx.impactBurst(at, Particle.SPLASH, 20, 0.4, 0.1);
        vfx.impactBurst(at, Particle.BUBBLE, 12, 0.3, 0.05);
        vfx.dustBurst(at, Color.fromRGB(90, 170, 220), 1.5f, 16, 0.4);
        for (int i = 1; i <= 6; i++) {
            vfx.later(i, () -> {
                if (!player.isValid() || player.isDead()) return;
                vfx.impactBurst(player.getLocation().add(0, 0.3, 0), Particle.SPLASH, 4, 0.2, 0.03);
            });
        }
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_TRIDENT_RIPTIDE_1, 0.9f, 1.2f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 0.8f, 1.0f, 0));
    }

    /** Floating-damage-number tint (no synthetic damage; kept themed for consistency). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(90, 170, 220);
    }
}
