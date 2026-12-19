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
 * <b>Piercing Line</b> — the Longsword's signature Tome (REDESIGN §R2.7). A committed forward thrust drives a
 * steel lance straight ahead, piercing every foe standing on the line — the Longsword's reach/precision fantasy,
 * distinct from Cleave's arc sweep. <b>Longsword-only</b> and <b>PvE-only</b>; every foe on the line is struck in a
 * single sanctioned window; per-target damage ≤18. (This is not the vanilla Spear {@code LUNGE} enchant — different
 * weapon, different mechanic.)
 */
public final class PiercingLineAbility implements Ability {

    @Override public String id() { return "piercing_line"; }
    @Override public String displayName() { return "Piercing Line"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    @Override public Set<WeaponStyle> supportedStyles() { return Set.of(WeaponStyle.LONGSWORD); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        // Tier improvements (R4, authored individually): Forged −1s cd · Tempered +1 range/width · Masterwork pierced Slow.
        long cooldownMs = ctx.cfgLong("piercing_line.cooldown-ms", 6000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("piercing_line.damage", 10.0), 18.0);
        final double range = ctx.cfgDouble("piercing_line.range", 8.0) + (ctx.atLeast(WeaponTier.TEMPERED) ? 1.0 : 0.0);
        final double width = ctx.cfgDouble("piercing_line.width", 1.2) + (ctx.atLeast(WeaponTier.TEMPERED) ? 0.4 : 0.0);
        final boolean slow = ctx.atLeast(WeaponTier.MASTERWORK);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        Vector look = ctx.horizontalLook();
        Vector origin = player.getLocation().toVector();
        double w2 = width * width;
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(origin).setY(0);
            double proj = to.dot(look);                       // distance along the thrust line
            if (proj < 0 || proj > range) continue;           // in front, within range
            double perp2 = to.lengthSquared() - proj * proj;  // squared perpendicular distance to the line
            if (perp2 <= w2) targets.add((LivingEntity) e);
        }
        if (!targets.isEmpty()) {
            ctx.abilityBurst(300, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    if (slow) t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 10, 0, false, true));
                    vfx.impactBurst(t.getLocation().add(0, 1.0, 0), Particle.CRIT, 6, 0.25, 0.05);
                }
            });
        }

        // A steel lance thrust straight forward (the reach identity), piercing every foe on the line.
        Location eye = player.getEyeLocation().subtract(0, 0.2, 0);
        Location end = eye.clone().add(look.clone().multiply(range));
        Color steel = Color.fromRGB(200, 215, 232);
        vfx.beam(eye, end, steel, 1.3f, 0.35);
        vfx.impactBurst(end, Particle.SWEEP_ATTACK, 1, 0, 0);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.9f, 1.2f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_THROW, 0.7f, 1.4f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(200, 215, 232);
    }
}
