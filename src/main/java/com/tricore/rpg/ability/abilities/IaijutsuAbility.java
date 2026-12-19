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
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Iaijutsu</b> — the Katana's signature Tome (REDESIGN §R2.7). A committed drawn-blade stance (a brief
 * anticipation windup), then one instant, decisive wide cut that cleaves everything in a frontal arc. It rewards
 * timing/commitment — the Katana fantasy — and reads unmistakably different from Cleave's travelling crescent.
 * <b>Katana-only</b> and <b>PvE-only</b>; the cut lands in a single sanctioned window; per-target damage ≤18.
 */
public final class IaijutsuAbility implements Ability {

    @Override public String id() { return "iaijutsu"; }
    @Override public String displayName() { return "Iaijutsu"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    @Override public Set<WeaponStyle> supportedStyles() { return Set.of(WeaponStyle.KATANA); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        // Tier improvements (R4, authored individually): Forged −1s cd · Tempered wider cut · Masterwork decisive Slow.
        long cooldownMs = ctx.cfgLong("iaijutsu.cooldown-ms", 7000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("iaijutsu.damage", 14.0), 18.0);
        final double range = ctx.cfgDouble("iaijutsu.range", 5.0) + (ctx.atLeast(WeaponTier.TEMPERED) ? 1.0 : 0.0);
        final double arc = ctx.cfgDouble("iaijutsu.arc-degrees", 100.0) + (ctx.atLeast(WeaponTier.TEMPERED) ? 10.0 : 0.0);
        final boolean slow = ctx.atLeast(WeaponTier.MASTERWORK);
        final int windup = (int) Math.max(3, ctx.cfgLong("iaijutsu.windup-ticks", 7));

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // ANTICIPATION — the drawn-blade stance: a tight gathering charge + a rising metallic ring.
        Location feet = player.getLocation();
        vfx.chargeUp(feet, Math.min(2.5, range * 0.5), windup, Color.fromRGB(180, 210, 245));
        vfx.playSignature(feet,
                new SoundLayer(Sound.ITEM_TRIDENT_RETURN, 0.7f, 1.9f, 0),
                new SoundLayer(Sound.BLOCK_NOTE_BLOCK_CHIME, 0.5f, 2.0f, 0));

        vfx.later(windup, () -> {
            if (!player.isValid() || player.isDead()) return;
            Vector look = ctx.horizontalLook();
            Vector origin = player.getLocation().toVector();
            double r2 = range * range;
            List<LivingEntity> targets = new ArrayList<>();
            for (Entity e : player.getNearbyEntities(range, range, range)) {
                if (!PvpPolicy.eligibleTarget(e)) continue;
                Vector to = e.getLocation().toVector().subtract(origin).setY(0);
                double d2 = to.lengthSquared();
                if (d2 > r2) continue;
                if (d2 < 1.0e-6 || Math.toDegrees(look.angle(to)) <= arc / 2.0) targets.add((LivingEntity) e);
            }
            if (!targets.isEmpty()) {
                ctx.abilityBurst(300, () -> {
                    for (LivingEntity t : targets) {
                        ctx.hit(t, damage);
                        if (slow) t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 15, 0, false, true));
                    }
                });
            }

            // The instant clean cut: one bright wide crescent flash across the arc + a decisive slash.
            Location eye = player.getEyeLocation().subtract(0, 0.3, 0);
            Color flash = Color.fromRGB(235, 245, 255);
            for (Vector o : AbilityVfxService.arcOffsets(look, range * 0.9, arc, 24)) {
                Location at = eye.clone().add(o.getX(), 0, o.getZ());
                vfx.impactBurst(at, Particle.SWEEP_ATTACK, 1, 0, 0);
                vfx.dustBurst(at, flash, 1.3f, 1, 0);
            }
            for (LivingEntity t : targets) vfx.impactBurst(t.getLocation().add(0, 1.0, 0), Particle.CRIT, 8, 0.3, 0.1);
            vfx.playSignature(player.getLocation(),
                    new SoundLayer(Sound.ITEM_TRIDENT_RIPTIDE_3, 0.9f, 1.6f, 0),
                    new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.4f, 0),
                    new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.4f, 2.0f, 0));
        });
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(180, 210, 245);
    }
}
