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

import java.util.Set;

/**
 * <b>Warcry</b> (R8) — an <b>AXE</b> <b>stance/buff</b> Tome. A rallying battle-shout: the wielder gains brief
 * <b>Strength</b> + <b>Resistance</b> (fight harder and take less), while nearby foes are cowed with <b>Weakness</b>
 * (their blows soften). It deals <b>no</b> damage — a pure momentum-swing button before or during a heavy fight, the
 * axe's utility identity distinct from its cleaves and chops.
 *
 * <p>The self-buffs land on the wielder only (allowed); the Weakness is <b>PvE-only</b> ({@link PvpPolicy#eligibleTarget}
 * — never a player) and applies no damage. No {@link AbilityContext#abilityBurst} (there is no synthetic damage).
 *
 * <p>Tier improvements: <b>Forged</b> −2 s cooldown · <b>Tempered</b> +1 Strength level &amp; longer duration ·
 * <b>Masterwork</b> the shout also grants brief Fire-scale toughness (an extra Resistance level).
 */
public final class WarcryAbility implements Ability {

    @Override public String id() { return "warcry"; }
    @Override public String displayName() { return "Warcry"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.AXE); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("warcry.cooldown-ms", 16000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 2000;              // Forged: −2s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final boolean tempered = ctx.atLeast(WeaponTier.TEMPERED);

        int duration = ctx.cfgInt("warcry.duration-ticks", 140) + (tempered ? 60 : 0);
        int strengthAmp = Math.min(2, ctx.cfgInt("warcry.strength-amp", 0) + (tempered ? 1 : 0));
        int resistanceAmp = ctx.cfgInt("warcry.resistance-amp", 0) + (ctx.atLeast(WeaponTier.MASTERWORK) ? 1 : 0);
        double radius = ctx.cfgDouble("warcry.radius", 6.0);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // Self rally (self-buffs only — never touch another player).
        player.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, duration, strengthAmp, false, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, duration, Math.min(3, resistanceAmp), false, true));

        // Cow nearby foes with Weakness (PvE-only, no damage).
        int weakenTicks = Math.max(20, duration / 2);
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            ((LivingEntity) e).addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, weakenTicks, 0, false, true));
        }

        // A commanding shout: an expanding shout ring + a raised-weapon flourish.
        Location at = player.getLocation();
        vfx.ring(at.clone().add(0, 0.3, 0), radius * 0.6, 22, Color.fromRGB(220, 150, 60), 1.4f);
        vfx.column(player.getEyeLocation(), 1.2, 5, Particle.CRIT);
        vfx.dustBurst(at.clone().add(0, 1.4, 0), Color.fromRGB(235, 175, 90), 1.5f, 18, 0.4);
        vfx.playSignature(at,
                new SoundLayer(Sound.ENTITY_RAVAGER_ROAR, 1.0f, 1.0f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 0.7f, 0),
                new SoundLayer(Sound.ENTITY_IRON_GOLEM_ATTACK, 0.6f, 1.1f, 2));
    }

    /** Floating-damage-number tint (no synthetic damage; kept themed for consistency). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(220, 150, 60);
    }
}
