package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.vfx.AbilityVfxService;
import com.tricore.rpg.vfx.AbilityVfxService.SoundLayer;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Set;

/**
 * <b>Last Stand</b> (R8) — a <b>SHIELD</b> <b>defensive clutch</b> Tome, the panic button. On a long cooldown the
 * wielder braces for a desperate hold: strong <b>Resistance</b>, a big wall of <b>Absorption</b> hearts, and
 * <b>Regeneration</b> to claw health back. Unlike Bulwark (a shorter stance that also pulls aggro), Last Stand is a
 * pure survival cooldown — the "don't die" button for a bad moment — and pulls no threat.
 *
 * <p>All effects are self-buffs (allowed — never touch another player); the ability deals no damage, so it opens no
 * ability burst. Works on any shield.
 *
 * <p>Tier improvements: <b>Forged</b> −3 s cooldown · <b>Tempered</b> +1 Resistance level · <b>Masterwork</b> a bigger
 * Absorption bubble &amp; stronger Regeneration.
 */
public final class LastStandAbility implements Ability {

    @Override public String id() { return "last_stand"; }
    @Override public String displayName() { return "Last Stand"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SHIELD); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("last_stand.cooldown-ms", 40000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 3000;              // Forged: −3s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final boolean masterwork = ctx.atLeast(WeaponTier.MASTERWORK);

        int duration = ctx.cfgInt("last_stand.duration-ticks", 140);
        int resistanceAmp = Math.min(3, ctx.cfgInt("last_stand.resistance-amp", 2) + (ctx.atLeast(WeaponTier.TEMPERED) ? 1 : 0));
        double hearts = ctx.cfgDouble("last_stand.absorption-hearts", 8.0);
        // Absorption grants 4 HP (= 2 hearts) per level, so amplifier = round(hearts/2) − 1. Masterwork adds a level.
        int absorptionAmp = Math.max(0, (int) Math.round(hearts / 2.0) - 1) + (masterwork ? 1 : 0);
        int regenAmp = ctx.cfgInt("last_stand.regen-amp", 0) + (masterwork ? 1 : 0);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // A desperate hold — pure self survival (never touch another player).
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, duration, resistanceAmp, false, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, duration, absorptionAmp, false, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, Math.min(duration, 100), regenAmp, false, true));

        // A radiant guard-dome flare around the wielder.
        Location at = player.getLocation();
        vfx.ring(at.clone().add(0, 0.2, 0), 2.5, 24, Color.fromRGB(255, 225, 140), 1.6f);
        vfx.ring(at.clone().add(0, 1.4, 0), 1.4, 16, Color.fromRGB(255, 235, 170), 1.3f);
        vfx.dustBurst(at.clone().add(0, 1.0, 0), Color.fromRGB(255, 230, 150), 1.7f, 28, 0.5);
        vfx.impactBurst(at.clone().add(0, 1.0, 0), Particle.TOTEM_OF_UNDYING, 20, 0.5, 0.15);
        vfx.playSignature(at,
                new SoundLayer(Sound.ITEM_SHIELD_BLOCK, 1.0f, 0.6f, 0),
                new SoundLayer(Sound.ITEM_TOTEM_USE, 0.5f, 1.2f, 0),
                new SoundLayer(Sound.ITEM_ARMOR_EQUIP_NETHERITE, 0.7f, 0.8f, 1));
    }

    /** Floating-damage-number tint (no synthetic damage; kept themed for consistency). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(255, 225, 140);
    }
}
