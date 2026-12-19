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
 * <b>Guardian Smash</b> (R8) — a <b>MACE</b> <b>defensive</b> Tome that fires on a genuine falling <b>smash attack</b>
 * ({@link Ability.Trigger#MACE_SMASH}), like Seismic Slam. The vanilla smash (and its Density/Breach/Wind Burst
 * enchants) lands in full; on top, the wielder converts the landing into a <b>bulwark</b>: a wall of <b>Absorption</b>
 * hearts plus brief <b>Resistance</b>. It is the tank-mace fantasy — dive into the pack and come up shielded — and
 * deals no synthetic damage itself (the smash already did), so it opens no ability burst.
 *
 * <p>The buffs land on the wielder only (allowed). Works on any mace.
 *
 * <p>Tier improvements: <b>Forged</b> −2 s cooldown · <b>Tempered</b> +1 Resistance level · <b>Masterwork</b> a bigger
 * Absorption bubble.
 */
public final class GuardianSmashAbility implements Ability {

    @Override public String id() { return "guardian_smash"; }
    @Override public String displayName() { return "Guardian Smash"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.MACE); }
    @Override public Trigger trigger() { return Trigger.MACE_SMASH; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("guardian_smash.cooldown-ms", 12000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 2000;              // Forged: −2s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();

        int duration = ctx.cfgInt("guardian_smash.duration-ticks", 120);
        int resistanceAmp = Math.min(3, ctx.cfgInt("guardian_smash.resistance-amp", 1)
                + (ctx.atLeast(WeaponTier.TEMPERED) ? 1 : 0));
        double hearts = ctx.cfgDouble("guardian_smash.absorption-hearts", 6.0);
        // Absorption grants 4 HP (= 2 hearts) per level, so amplifier = round(hearts/2) − 1. Masterwork adds a level.
        int absorptionAmp = Math.max(0, (int) Math.round(hearts / 2.0) - 1) + (ctx.atLeast(WeaponTier.MASTERWORK) ? 1 : 0);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // Convert the landing into a bulwark (self-buffs only — never touch another player).
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, duration, resistanceAmp, false, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, duration, absorptionAmp, false, true));

        // A protective guard-dome pulse rising from the impact.
        Location at = player.getLocation();
        vfx.ring(at.clone().add(0, 0.2, 0), 3.0, 26, Color.fromRGB(210, 190, 120), 1.5f);
        vfx.dustBurst(at.clone().add(0, 1.0, 0), Color.fromRGB(230, 210, 140), 1.6f, 24, 0.5);
        vfx.impactBurst(at.clone().add(0, 1.0, 0), Particle.ENCHANTED_HIT, 14, 0.4, 0.02);
        vfx.playSignature(at,
                new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.8f, 0.6f, 0),
                new SoundLayer(Sound.ITEM_SHIELD_BLOCK, 1.0f, 0.8f, 0),
                new SoundLayer(Sound.ITEM_ARMOR_EQUIP_NETHERITE, 0.7f, 0.9f, 1));
    }

    /** Floating-damage-number tint (no synthetic damage; kept themed for consistency). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(210, 190, 120);
    }
}
