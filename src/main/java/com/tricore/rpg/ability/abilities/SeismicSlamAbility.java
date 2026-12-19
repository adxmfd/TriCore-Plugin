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
 * <b>Seismic Slam</b> (canon {@code tome_seismic}) — the reference <b>MACE</b> Tome, proving the dispatcher isn't melee-
 * right-click / bow-only: it fires on a genuine vanilla <b>smash attack</b> ({@link Ability.Trigger#MACE_SMASH}), riding
 * the Mace's native falling-smash mechanic rather than a bolted-on right click (REDESIGN §R3, canon/tomes.md §3 — "a
 * smash (falling) attack"). The vanilla smash + its Density/Breach/Wind Burst enchants still land in full; this only
 * adds a <b>PvE-only</b> shockwave that ripples out from the impact, damaging and staggering surrounding mobs.
 *
 * <p>Because a smash requires falling onto the target, the smash itself is the anticipation — the shockwave erupts
 * immediately (no windup). Damage stays Minecraft-scale (≤18); the AoE is dealt inside one sanctioned window so the
 * multi-target hit never trips Watchdog. It deliberately does <b>not</b> reproduce Density/Breach/Wind Burst — those are
 * real Mace enchants (spine/weapon-styles §2.1); Seismic Slam is a distinct active combat moment (a staggering quake).
 */
public final class SeismicSlamAbility implements Ability {

    @Override public String id() { return "seismic"; }
    @Override public String displayName() { return "Seismic Slam"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.MACE); }
    @Override public Trigger trigger() { return Trigger.MACE_SMASH; }

    @Override
    public void run(AbilityContext ctx) {
        // Tier improvements (tomes.md §5): Forged +1 radius · Tempered −2s cd · Masterwork edge root (stronger Slow).
        long cooldownMs = ctx.cfgLong("seismic.cooldown-ms", 10000);
        if (ctx.atLeast(WeaponTier.TEMPERED)) cooldownMs -= 2000;
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("seismic.damage", 6.0), 18.0);
        final double radius = Math.min(11.0, ctx.cfgDouble("seismic.radius", 4.5)
                + (ctx.atLeast(WeaponTier.FORGED) ? 1.0 : 0.0));
        final int slowAmp = ctx.atLeast(WeaponTier.MASTERWORK) ? 3 : 1;   // Masterwork: a brief root, not just a stagger
        final int slowTicks = ctx.atLeast(WeaponTier.MASTERWORK) ? 60 : 40;

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        Location center = player.getLocation();
        Vector origin = center.toVector();
        double r2 = radius * radius;
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            if (e.getLocation().toVector().subtract(origin).lengthSquared() <= r2) targets.add((LivingEntity) e);
        }
        if (!targets.isEmpty()) {
            ctx.abilityBurst(500, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, slowTicks, slowAmp, false, true)); // stagger/root
                }
            });
        }

        // Impact spectacle: an expanding quake ring + radial cracks + a heavy boom.
        BlockData crack = center.clone().subtract(0, 1, 0).getBlock().getBlockData();
        if (crack.getMaterial().isAir()) crack = Material.STONE.createBlockData();
        vfx.groundShockwave(center, 1.0, radius, 10, Color.fromRGB(150, 120, 90), crack);
        vfx.crackedGround(center, radius, 10, crack);
        vfx.column(center.clone().add(0, 0.2, 0), 2.4, 8, Particle.CLOUD);
        vfx.impactBurst(center.clone().add(0, 0.2, 0), Particle.EXPLOSION, 3, 0.6, 0);
        vfx.dustBurst(center.clone().add(0, 0.3, 0), Color.fromRGB(130, 105, 75), 2.2f, 50, radius * 0.35);
        vfx.playSignature(center,
                new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.9f, 0.5f, 0),
                new SoundLayer(Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 0.7f, 0),
                new SoundLayer(Sound.ENTITY_IRON_GOLEM_ATTACK, 0.8f, 0.6f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(150, 120, 90);
    }
}
