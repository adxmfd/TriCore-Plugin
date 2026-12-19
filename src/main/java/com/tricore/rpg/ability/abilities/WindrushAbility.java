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
 * <b>Windrush</b> (R8) — the <b>BOW</b> <b>mobility</b> Tome (the roster's ranged kiting tool). On a fully-drawn release
 * the bow's normal (vanilla) arrow still fires and works in PvP; Windrush adds a gust that <b>launches the archer
 * backward and up</b> — a hop to open distance from what you just shot at. It is a pure self-mobility button: it deals
 * <b>no</b> damage and never touches another entity, so it opens no ability burst. The archer's answer to a melee foe
 * closing in.
 *
 * <p>Fired from {@code BowAbilityListener} on a fully-drawn shot; the leap rides {@link AbilityContext#launchGrace()} so
 * the airtime is never read as flight (spine §3.0). Anti-cheat SAFE — the cooldown is the rate limiter.
 *
 * <p>Style-agnostic — every bow style gets the same kiting hop. Tier improvements: <b>Forged</b> −1 s cooldown ·
 * <b>Tempered</b> +hop distance · <b>Masterwork</b> a brief slow-fall so the archer floats down and keeps firing.
 */
public final class WindrushAbility implements Ability {

    @Override public String id() { return "windrush"; }
    @Override public String displayName() { return "Windrush"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.BOW); }
    // supportedStyles() empty → every BOW style.
    @Override public Trigger trigger() { return Trigger.BOW_FULL_DRAW; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("windrush.cooldown-ms", 7000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        double back = ctx.cfgDouble("windrush.back-power", 0.9) + (ctx.atLeast(WeaponTier.TEMPERED) ? 0.25 : 0.0);
        double up = ctx.cfgDouble("windrush.up-power", 0.45);
        final boolean glide = ctx.atLeast(WeaponTier.MASTERWORK);

        ctx.launchGrace();
        // A gust pushing the archer AWAY from where they are looking (kite back off the shot).
        Vector away = ctx.horizontalLook().multiply(-back).setY(up);
        player.setVelocity(away);
        if (glide) {
            player.addPotionEffect(new org.bukkit.potion.PotionEffect(
                    org.bukkit.potion.PotionEffectType.SLOW_FALLING, 60, 0, false, true));
        }

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // A whirl of wind at the archer's feet.
        vfx.impactBurst(player.getLocation().add(0, 0.3, 0), Particle.CLOUD, 18, 0.4, 0.08);
        vfx.dustBurst(player.getLocation().add(0, 1.0, 0), Color.fromRGB(200, 235, 255), 1.4f, 14, 0.4);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_BREEZE_SHOOT, 1.0f, 1.1f, 0),
                new SoundLayer(Sound.ENTITY_BREEZE_JUMP, 0.8f, 1.0f, 0),
                new SoundLayer(Sound.ENTITY_PHANTOM_FLAP, 0.6f, 1.4f, 0));
    }

    /** Floating-damage-number tint (no synthetic damage; kept themed for consistency). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(200, 235, 255);
    }
}
