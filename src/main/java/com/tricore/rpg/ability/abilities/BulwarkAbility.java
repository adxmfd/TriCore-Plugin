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
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Set;

/**
 * <b>Bulwark Stance</b> — the <b>Shield</b> tank Tome (REDESIGN §R5, {@code tomes.md} §5 {@code tome_bulwark}). A
 * defensive burst: the player gains brief <b>Resistance</b> (mitigation) + <b>Absorption</b> hearts, and pulses
 * <b>threat</b> onto nearby mobs (they retarget the tank) while briefly <b>Slowing</b> them (peel). The self-buffs
 * land on the player; the threat/Slow are <b>PvE-only</b> (they never affect a player) and deal <b>no</b> damage.
 *
 * <p>Activation is <b>SNEAK + right-click</b> so a plain right-click still raises the vanilla shield block (the
 * dispatcher only cancels the interaction while sneaking).
 *
 * <p>Tier improvements ({@code tomes.md} §5): <b>Forged</b> −1 s cooldown · <b>Tempered</b> +duration and +1
 * Resistance level (more mitigation) · <b>Masterwork</b> stronger Absorption (an extra level).
 */
public final class BulwarkAbility implements Ability {

    @Override public String id() { return "bulwark"; }
    @Override public String displayName() { return "Bulwark Stance"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SHIELD); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("bulwark.cooldown-ms", 12000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final boolean tempered = ctx.atLeast(WeaponTier.TEMPERED);

        int duration = ctx.cfgInt("bulwark.duration-ticks", 100) + (tempered ? 40 : 0);
        int resistanceAmp = Math.min(3, ctx.cfgInt("bulwark.resistance-amp", 1) + (tempered ? 1 : 0));
        double hearts = ctx.cfgDouble("bulwark.absorption-hearts", 4.0);
        // Absorption grants 4 HP (= 2 hearts) per level, so amplifier = round(hearts/2) − 1. Masterwork adds a level.
        int absorptionAmp = Math.max(0, (int) Math.round(hearts / 2.0) - 1) + (ctx.atLeast(WeaponTier.MASTERWORK) ? 1 : 0);
        double radius = ctx.cfgDouble("bulwark.radius", 5.0);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // Self-buffs on the tank: mitigation + a bubble of absorption hearts (allowed on the player).
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, duration, resistanceAmp, false, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, duration, absorptionAmp, false, true));

        // Peel: pull nearby mobs' attention to the tank and briefly Slow them (PvE-only, no damage).
        int slowTicks = Math.max(20, duration / 2);
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            if (e instanceof Mob mob) mob.setTarget(player);
            ((LivingEntity) e).addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, slowTicks, 0, false, true));
        }

        // A protective ward pulse — a golden guard ring + shield clang.
        Location at = player.getLocation().add(0, 1.0, 0);
        vfx.ring(player.getLocation().add(0, 0.2, 0), radius, 28, Color.fromRGB(210, 190, 120), 1.4f);
        vfx.dustBurst(at, Color.fromRGB(230, 210, 140), 1.5f, 24, 0.5);
        vfx.impactBurst(at, Particle.ENCHANTED_HIT, 12, 0.4, 0.02);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_SHIELD_BLOCK, 1.0f, 0.8f, 0),
                new SoundLayer(Sound.ITEM_ARMOR_EQUIP_IRON, 0.8f, 0.9f, 0),
                new SoundLayer(Sound.BLOCK_ANVIL_USE, 0.5f, 1.2f, 2));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(210, 190, 120);
    }
}
