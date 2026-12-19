package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.vfx.AbilityVfxService;
import com.tricore.rpg.vfx.AbilityVfxService.SoundLayer;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Soul Harvest</b> — the baked mechanic of the <b>Gravekeeper's Greatslab</b> Boss Unique
 * ({@code bossunique_gravekeeper}, canon {@code boss-uniques.md} §3.1). A <b>wider</b>, boss-tier echo of the
 * Gravekeeper's Signature {@link SoulCleaveAbility}: a broad frontal soul-cleave that cuts every mob in front,
 * <b>lifesteals a small capped amount per foe struck</b> (no overheal — sustain stays under the spine §3.5 HPS
 * scale), and <b>executes</b> any foe already below a low health fraction for a heavier finisher (the boss's own
 * Soul Harvest self-heal, player-sized).
 *
 * <p><b>PvE-only</b> — the cut lands in one sanctioned {@link AbilityContext#abilityBurst} on
 * {@link PvpPolicy#eligibleTarget} mobs only; the ordinary per-hit is clamped to the spine §3 <b>≤18</b> ceiling and
 * the execute finisher to the ult band <b>≤24</b>. A Boss Unique is <b>not tiered</b> (canon {@code boss-uniques.md}
 * §1), so there is no Forged/Tempered/Masterwork branching here. It accepts <b>any Sword style</b>
 * ({@code supportedStyles()} empty); the Greatslab is minted on a {@code NETHERITE_SWORD} carrying its own
 * {@link com.tricore.rpg.style.WeaponStyle#GRAVEKEEPER_GREATSLAB} style (R8), so {@link AbilityContext#style()} is
 * normally that style — the wide cleave here is independent of it (the style tunes only the base melee swing).
 */
public final class SoulHarvestAbility implements Ability {

    @Override public String id() { return "soul_harvest"; }
    @Override public String displayName() { return "Soul Harvest"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    @Override public Set<WeaponStyle> supportedStyles() { return Set.of(); } // every sword style
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("soul_harvest.cooldown-ms", 40000);
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("soul_harvest.damage", 12.0), 18.0);
        final double radius = ctx.cfgDouble("soul_harvest.radius", 5.5);          // wider than Soul Cleave (4.0)
        final double arc = ctx.cfgDouble("soul_harvest.arc-degrees", 150.0);      // wider arc than Soul Cleave (120)
        final double perHit = ctx.cfgDouble("soul_harvest.lifesteal-per-hit", 1.5);
        final double lifestealCap = ctx.cfgDouble("soul_harvest.lifesteal-cap", 6.0);
        final double executeThreshold = clamp01(ctx.cfgDouble("soul_harvest.execute-threshold", 0.30));
        final double executeDamage = Math.min(ctx.cfgDouble("soul_harvest.execute-damage", 22.0), 24.0); // ult band ≤24

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        final AttributeInstance maxAttr = player.getAttribute(Attribute.MAX_HEALTH);
        final double maxHp = maxAttr != null ? maxAttr.getValue() : 20.0;

        // ---- targeting: a wide flattened frontal arc (same plane the crescent VFX draws on) ----
        final Vector look = ctx.horizontalLook();
        final double r2 = radius * radius;
        final Vector origin = player.getLocation().toVector();
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(origin).setY(0);
            double d2 = to.lengthSquared();
            if (d2 > r2) continue;
            if (d2 < 1.0e-6 || Math.toDegrees(look.angle(to)) <= arc / 2.0) targets.add((LivingEntity) e);
        }

        if (!targets.isEmpty()) {
            ctx.abilityBurst(500, () -> {
                for (LivingEntity t : targets) {
                    AttributeInstance tm = t.getAttribute(Attribute.MAX_HEALTH);
                    double tMax = tm != null ? tm.getValue() : t.getHealth();
                    boolean execute = tMax > 0 && t.getHealth() <= tMax * executeThreshold;
                    ctx.hit(t, execute ? executeDamage : damage);
                    Location soul = t.getLocation().add(0, 1.0, 0);
                    vfx.impactBurst(soul, Particle.SOUL, execute ? 12 : 6, 0.3, 0.03);
                    vfx.impactBurst(soul, Particle.SCULK_SOUL, execute ? 8 : 4, 0.25, 0.02);
                    if (execute) {
                        vfx.impactBurst(soul, Particle.SOUL_FIRE_FLAME, 18, 0.4, 0.06);
                        soul.getWorld().playSound(soul, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.6f, 1.5f);
                    }
                }
            });
            // Lifesteal: per foe struck, capped per swing, then clamped to max health (never overheal).
            double heal = Math.min(targets.size() * perHit, lifestealCap);
            if (heal > 0 && maxHp > 0) {
                double newHp = Math.min(maxHp, player.getHealth() + heal);
                if (newHp > player.getHealth()) player.setHealth(Math.max(0.0, newHp));
                Location self = player.getLocation().add(0, 1.0, 0);
                vfx.impactBurst(self, Particle.HEART, 3, 0.3, 0.0);
                vfx.impactBurst(self, Particle.SCULK_CHARGE_POP, 10, 0.4, 0.06);
                vfx.playSignature(player.getLocation(),
                        new SoundLayer(Sound.ENTITY_ALLAY_ITEM_TAKEN, 0.7f, 0.8f, 0),
                        new SoundLayer(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.5f, 1.3f, 1));
            }
        }

        // ---- signature VFX: a wide soul-cyan crescent trailing spectral souls (#7FE3D6) ----
        Color soulCyan = Color.fromRGB(127, 227, 214);
        vfx.travelingCrescent(player.getEyeLocation().subtract(0, 0.4, 0), look, radius, arc, 8, soulCyan, 1.8f,
                front -> front.getWorld().spawnParticle(Particle.SCULK_SOUL, front, 1, 0.06, 0.06, 0.06, 0.0));
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.BLOCK_SCULK_CATALYST_BLOOM, 1.0f, 0.7f, 0),
                new SoundLayer(Sound.ENTITY_WITHER_SHOOT, 0.5f, 0.6f, 0),
                new SoundLayer(Sound.ENTITY_VEX_CHARGE, 0.7f, 0.7f, 2));
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1.0);
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(127, 227, 214);
    }
}
