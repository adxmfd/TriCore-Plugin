package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.vfx.AbilityVfxService;
import com.tricore.rpg.vfx.AbilityVfxService.SoundLayer;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Set;

/**
 * <b>Shield Bash</b> — the <b>Shield</b> control Tome (REDESIGN §R5). A short forward shove and one solid hit that
 * <b>stuns</b> the facing mob: a deep, brief Slowness (a high amplifier ≈ a root) locks it in place. <b>Shield-only</b>
 * and <b>PvE-only</b> (it only strikes/CCs a mob — never a player); the single hit lands in one sanctioned window;
 * damage ≤18.
 *
 * <p>Activation is <b>SNEAK + right-click</b> so a plain right-click still raises the vanilla shield block. Both
 * Shield Tomes share the sneak trigger — an item carries only one Tome, so there is no conflict.
 *
 * <p>Tier improvements ({@code tomes.md} §5): <b>Forged</b> −1 s cooldown · <b>Tempered</b> a longer stun ·
 * <b>Masterwork</b> also applies brief Mining Fatigue + Weakness (a crippling bash).
 */
public final class ShieldBashAbility implements Ability {

    @Override public String id() { return "shield_bash"; }
    @Override public String displayName() { return "Shield Bash"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SHIELD); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("shield_bash.cooldown-ms", 9000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("shield_bash.damage", 5.0), 18.0);
        final double range = ctx.cfgDouble("shield_bash.range", 3.0);
        final int stunTicks = ctx.cfgInt("shield_bash.stun-ticks", 40) + (ctx.atLeast(WeaponTier.TEMPERED) ? 20 : 0);
        final boolean debuff = ctx.atLeast(WeaponTier.MASTERWORK);

        // The facing mob: the one aimed at, else the nearest eligible foe in the frontal line within range.
        LivingEntity target = aimedMob(player, range);
        if (target == null) target = frontMob(player, range);
        if (target == null) {
            ctx.denied("No foe to bash.");
            return; // no cooldown burned when nothing is in front
        }
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        final Vector look = ctx.horizontalLook();
        final LivingEntity foe = target;
        ctx.abilityBurst(300, () -> {
            ctx.hit(foe, damage);
            foe.setVelocity(look.clone().multiply(0.9).setY(0.25));                                        // the shove
            foe.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, stunTicks, 6, false, true));   // the stun (≈ root)
            if (debuff) {
                foe.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, stunTicks, 2, false, true));
                foe.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, stunTicks, 1, false, true));
            }
        });

        Location impact = foe.getLocation().add(0, 1.0, 0);
        vfx.impactBurst(impact, Particle.CRIT, 12, 0.3, 0.1);
        vfx.impactBurst(impact, Particle.CLOUD, 8, 0.3, 0.05);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_SHIELD_BLOCK, 1.0f, 0.7f, 0),
                new SoundLayer(Sound.ENTITY_IRON_GOLEM_ATTACK, 0.9f, 1.1f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.8f, 1.0f, 0));
    }

    /** The eligible mob the player is directly aiming at within {@code range}, or null. */
    private static LivingEntity aimedMob(Player player, double range) {
        RayTraceResult ray = player.rayTraceEntities((int) Math.ceil(range));
        if (ray != null && ray.getHitEntity() instanceof LivingEntity le && PvpPolicy.eligibleTarget(le)) {
            return le;
        }
        return null;
    }

    /** The nearest eligible mob in a narrow frontal line within {@code range} (fallback when the ray misses). */
    private static LivingEntity frontMob(Player player, double range) {
        Vector look = player.getEyeLocation().getDirection().setY(0);
        if (look.lengthSquared() < 1.0e-6) return null;
        look.normalize();
        Vector origin = player.getLocation().toVector();
        LivingEntity best = null;
        double bestProj = Double.MAX_VALUE;
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(origin).setY(0);
            double proj = to.dot(look);
            if (proj <= 0 || proj > range) continue;
            double perp2 = to.lengthSquared() - proj * proj;
            if (perp2 > 1.5 * 1.5) continue;                    // narrow forward line
            if (proj < bestProj) { bestProj = proj; best = (LivingEntity) e; }
        }
        return best;
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(150, 180, 210);
    }
}
