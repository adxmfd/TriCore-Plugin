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
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.data.BlockData;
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
 * <b>Groundbreaker</b> (Ground Slam) — the showcase ability (REDESIGN §R2.6 §9). A short anticipation (raised-weapon
 * telegraph), then a heavy downward slam that erupts an expanding ground shockwave, launches and staggers every mob
 * in range, and layers an anvil-fall + explosion impact. <b>PvE-only</b> (the launch/CC is custom and never touches a
 * player); dealt in one sanctioned window. No permanent terrain damage — the debris is particles only.
 *
 * <p>Style variants: <b>Greatsword</b> is enormous (wide shockwave, big displacement, extra anvil layers);
 * Longsword is a touch bigger than Standard; Dagger/Katana are incompatible (declared via {@link #supportedStyles}).
 * Works on an AXE too (no style → the Standard variant).
 */
public final class GroundSlamAbility implements Ability {

    @Override public String id() { return "groundslam"; }
    @Override public String displayName() { return "Groundbreaker"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD, VanillaWeaponCategory.AXE); }
    @Override public Set<WeaponStyle> supportedStyles() {
        // R8: also allow the Gravekeeper's Greatslab (heavy sword) so that boss unique's Soul Harvest (RIGHT_CLICK)
        // can pair with a compatible SNEAK tome — its two tome slots stay usable.
        return Set.of(WeaponStyle.STANDARD_SWORD, WeaponStyle.LONGSWORD, WeaponStyle.GREATSWORD,
                WeaponStyle.GRAVEKEEPER_GREATSLAB);
    }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("groundslam.cooldown-ms", 12000);
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();

        // Style scaling — geometry/feel only, never damage.
        double scale = switch (ctx.style() == null ? WeaponStyle.STANDARD_SWORD : ctx.style()) {
            case GREATSWORD -> 2.0;
            case LONGSWORD -> 1.25;
            default -> 1.0;
        };
        boolean greatsword = ctx.style() == WeaponStyle.GREATSWORD;

        final double damage = Math.min(ctx.cfgDouble("groundslam.damage", 6.0), 18.0);
        // Tier improvements (tomes.md §5): Forged +1 block radius · Tempered +1s land Slow · Masterwork lingering stagger.
        final double radius = Math.min(11.0, ctx.cfgDouble("groundslam.radius", 4.5) * scale
                + (ctx.atLeast(WeaponTier.FORGED) ? 1.0 : 0.0));                                  // 8–10 for greatsword
        final int slowTicks = ctx.atLeast(WeaponTier.TEMPERED) ? 60 : 40;
        final boolean linger = ctx.atLeast(WeaponTier.MASTERWORK);
        final double knockup = ctx.cfgDouble("groundslam.knockup", 0.6) * (greatsword ? 1.5 : 1.0);
        final double push = 0.5 * scale;
        int windup = (int) Math.max(3, ctx.cfgLong("groundslam.windup-ticks", 8));

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null); // action-bar label immediately; the real spectacle is the impact

        // --- ANTICIPATION: raised-weapon telegraph at the feet + a rising note ---
        Location feet = player.getLocation();
        vfx.telegraphRing(feet, Math.min(3.5, radius * 0.5), windup, Color.fromRGB(120, 90, 60));
        vfx.chargeUp(feet, Math.min(4.0, radius * 0.6), windup, Color.fromRGB(150, 110, 70));
        vfx.column(player.getEyeLocation(), 1.2, 6, Particle.CRIT);
        vfx.playSignature(feet,
                new SoundLayer(Sound.ITEM_ARMOR_EQUIP_NETHERITE, 0.7f, 0.6f, 0),
                new SoundLayer(Sound.BLOCK_ANVIL_FALL, 0.4f, 1.6f, 0));

        // --- ACTION + IMPACT after the windup ---
        vfx.later(windup, () -> {
            if (!player.isValid() || player.isDead()) return;
            Location center = player.getLocation();

            List<LivingEntity> targets = new ArrayList<>();
            double r2 = radius * radius;
            Vector origin = center.toVector();
            for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
                if (!PvpPolicy.eligibleTarget(e)) continue;
                if (e.getLocation().toVector().subtract(origin).lengthSquared() <= r2) targets.add((LivingEntity) e);
            }

            if (!targets.isEmpty()) {
                ctx.abilityBurst(500, () -> {
                    for (LivingEntity t : targets) {
                        ctx.hit(t, damage);
                        Vector out = t.getLocation().toVector().subtract(origin).setY(0);
                        if (out.lengthSquared() < 1.0e-4) out = player.getLocation().getDirection().setY(0);
                        out = out.normalize().multiply(push).setY(Math.max(0.2, knockup));
                        t.setVelocity(out);
                        t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, slowTicks, 1, false, true)); // stagger
                    }
                });
            }

            // Masterwork: a brief lingering shockwave that staggers foes entering the crater (~1.5s), PvE-only CC.
            if (linger) {
                for (int t = 12; t <= 36; t += 12) {
                    vfx.later(t, () -> {
                        for (Entity e : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
                            if (!PvpPolicy.eligibleTarget(e)) continue;
                            if (e.getLocation().toVector().subtract(center.toVector()).lengthSquared() <= radius * radius) {
                                ((LivingEntity) e).addPotionEffect(
                                        new PotionEffect(PotionEffectType.SLOWNESS, 20, 0, false, true));
                            }
                        }
                        vfx.telegraphRing(center, radius, 2, Color.fromRGB(120, 90, 60));
                    });
                }
            }

            // Shockwave + debris + impact burst.
            BlockData crack = center.clone().subtract(0, 1, 0).getBlock().getBlockData();
            if (crack.getMaterial().isAir()) crack = Material.STONE.createBlockData();
            vfx.groundShockwave(center, 1.0, radius, greatsword ? 12 : 9, Color.fromRGB(150, 110, 70), crack);
            vfx.crackedGround(center, radius, greatsword ? 12 : 8, crack);
            vfx.column(center.clone().add(0, 0.2, 0), greatsword ? 3.0 : 2.0, greatsword ? 10 : 7, Particle.CLOUD);
            vfx.impactBurst(center.clone().add(0, 0.2, 0), Particle.EXPLOSION, greatsword ? 4 : 2, 0.6, 0);
            if (greatsword) vfx.impactBurst(center.clone().add(0, 0.3, 0), Particle.EXPLOSION_EMITTER, 1, 0, 0);
            vfx.dustBurst(center.clone().add(0, 0.3, 0), Color.fromRGB(120, 95, 65), 2.2f, greatsword ? 60 : 40, radius * 0.35);

            SoundLayer[] sig = greatsword
                    ? new SoundLayer[]{
                        new SoundLayer(Sound.BLOCK_ANVIL_LAND, 1.0f, 0.5f, 0),
                        new SoundLayer(Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 0.6f, 0),
                        new SoundLayer(Sound.ENTITY_IRON_GOLEM_ATTACK, 1.0f, 0.7f, 0),
                        new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.7f, 0.8f, 3)}
                    : new SoundLayer[]{
                        new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.8f, 0.7f, 0),
                        new SoundLayer(Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 0.9f, 0)};
            vfx.playSignature(center, sig);
        });
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(150, 110, 70);
    }
}
