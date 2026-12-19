package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.vfx.AbilityVfxService;
import com.tricore.rpg.vfx.AbilityVfxService.SoundLayer;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Color;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Set;

/**
 * <b>Crashing Leap</b> (R8) — a <b>MACE</b> <b>mobility</b> Tome that sets up the mace's own identity. It launches the
 * wielder up and forward so they can come down in a genuine vanilla <b>smash attack</b> (which the mace's native
 * mechanic — and any Density/Breach/Wind Burst enchants, and a Seismic/Ember/Guardian smash Tome — resolves on impact).
 * The leap itself deals <b>no</b> damage; it is the enabler that lets a mace player reach a target and turn height into
 * a smash on demand, instead of waiting for terrain to fall from.
 *
 * <p>The leap rides {@link AbilityContext#launchGrace()} so the airtime is never read as flight (spine §3.0).
 * Activation is <b>SNEAK + right-click</b> (a plain right-click does nothing on a vanilla mace, so this never fights a
 * vanilla action). Works on any mace.
 *
 * <p>Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> +leap height (a higher smash) · <b>Masterwork</b>
 * grants brief Slow-Falling control so the wielder can aim the descent onto a target.
 */
public final class CrashingLeapAbility implements Ability {

    @Override public String id() { return "crashing_leap"; }
    @Override public String displayName() { return "Crashing Leap"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.MACE); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("crashing_leap.cooldown-ms", 9000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        double up = ctx.cfgDouble("crashing_leap.up-power", 1.05) + (ctx.atLeast(WeaponTier.TEMPERED) ? 0.2 : 0.0);
        double forward = ctx.cfgDouble("crashing_leap.forward-power", 0.55);
        final boolean glide = ctx.atLeast(WeaponTier.MASTERWORK);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.launchGrace();

        // Up-and-forward launch: turn a right-click into height so the wielder can come down in a real smash.
        Vector leap = ctx.horizontalLook().multiply(forward).setY(up);
        player.setVelocity(leap);
        ctx.activated(displayName(), null, null);

        // Masterwork: a brief glide so the descent can be steered onto a target before the smash.
        if (glide) {
            player.addPotionEffect(new org.bukkit.potion.PotionEffect(
                    org.bukkit.potion.PotionEffectType.SLOW_FALLING, 40, 0, false, true));
        }

        vfx.column(player.getLocation().add(0, 0.2, 0), 1.4, 6, Particle.CLOUD);
        vfx.dustBurst(player.getLocation().add(0, 0.3, 0), Color.fromRGB(150, 120, 90), 1.6f, 20, 0.4);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_IRON_GOLEM_ATTACK, 0.8f, 0.7f, 0),
                new SoundLayer(Sound.BLOCK_ANVIL_FALL, 0.5f, 1.4f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_RIPTIDE_2, 0.6f, 1.0f, 0));
    }

    /** Floating-damage-number tint (no synthetic damage; kept themed for consistency). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(150, 120, 90);
    }
}
