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
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Taunt</b> (canon {@code tome_taunt}) — a <b>MACE</b> Tome (tomes.md §5), the Tank's aggro tool. On a genuine
 * falling <b>smash</b> ({@link Ability.Trigger#MACE_SMASH}, like Seismic Slam) it forces every nearby hostile mob to
 * target the wielder (cast to {@link Mob} + {@link Mob#setTarget}) and shoves them outward a little — pulling the room
 * onto the tank. It deals <b>no</b> direct synthetic damage (the vanilla smash itself is untouched), so it opens no
 * ability burst. <b>PvE-only</b>: only {@link PvpPolicy#eligibleTarget} mobs are affected, never a player. The taunt is
 * re-asserted a few times across its duration so the aggro holds briefly rather than being re-evaluated away instantly.
 */
public final class TauntAbility implements Ability {

    @Override public String id() { return "taunt"; }
    @Override public String displayName() { return "Taunt"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.MACE); }
    @Override public Trigger trigger() { return Trigger.MACE_SMASH; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("taunt.cooldown-ms", 12000);
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        // Tier improvements: Forged +radius · Tempered longer taunt · Masterwork brief Resistance I to the player.
        double radius = ctx.cfgDouble("taunt.radius", 6.0) + (ctx.atLeast(WeaponTier.FORGED) ? 2.0 : 0.0);
        int tauntTicks = (int) Math.max(1, ctx.cfgLong("taunt.duration-ticks", 100))
                + (ctx.atLeast(WeaponTier.TEMPERED) ? 60 : 0);
        final double knockback = ctx.cfgDouble("taunt.knockback", 0.4);
        final double r = Math.min(12.0, radius);
        if (ctx.atLeast(WeaponTier.MASTERWORK)) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, tauntTicks, 0, false, true));
        }

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        double r2 = r * r;
        Vector origin = player.getLocation().toVector();
        List<Mob> taunted = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(r, r, r)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;          // never touches players (PvE-only)
            if (!(e instanceof Mob mob)) continue;               // only AI mobs can be force-targeted
            if (e.getLocation().toVector().subtract(origin).lengthSquared() > r2) continue;
            mob.setTarget(player);                               // force aggro onto the tank
            taunted.add(mob);
            Vector shove = mob.getLocation().toVector().subtract(origin).setY(0);
            if (shove.lengthSquared() < 1.0e-4) shove = player.getLocation().getDirection().setY(0);
            mob.setVelocity(mob.getVelocity().add(shove.normalize().multiply(knockback).setY(0.12)));
            Location head = mob.getLocation().add(0, mob.getHeight() + 0.3, 0);
            head.getWorld().spawnParticle(Particle.ANGRY_VILLAGER, head, 3, 0.2, 0.2, 0.2, 0);
        }

        // Keep the aggro sticky for the duration: re-assert the target periodically (no re-shove).
        int reasserts = Math.max(0, tauntTicks / 20);
        for (int i = 1; i <= reasserts; i++) {
            ctx.vfx().later(i * 20, () -> {
                if (!player.isValid() || player.isDead()) return;
                for (Mob m : taunted) {
                    if (m.isValid() && !m.isDead()) m.setTarget(player);
                }
            });
        }

        // A commanding roar + a shove ring around the tank.
        AbilityVfxService vfx = ctx.vfx();
        vfx.ring(player.getLocation().add(0, 0.3, 0), r * 0.6, 20, Color.fromRGB(200, 60, 40), 1.3f);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_RAVAGER_ROAR, 1.0f, 0.9f, 0),
                new SoundLayer(Sound.ENTITY_IRON_GOLEM_ATTACK, 0.8f, 0.8f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(210, 70, 50);
    }
}
