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
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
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
 * <b>Soul Cleave</b> — the Gravekeeper's signature Tome (canon {@code tomes.md} §6.1). A frontal-arc cleave that
 * cuts every mob in front and <b>drags a sliver of their soul back into the wielder</b> — a small, <b>capped</b>
 * lifesteal per foe struck. It reads unmistakably apart from {@link CleaveAbility}: soul-cyan spectral VFX, souls
 * spiralling from each cut foe into the player, and a heal only ever up to full (never overheal).
 *
 * <p><b>PvE-only</b> — the cut lands in one sanctioned {@code abilityBurst}, only on {@link PvpPolicy#eligibleTarget}
 * mobs, per-hit ≤18. The lifesteal is capped <em>per swing</em> (config) so it never trivialises damage, and the heal
 * clamps to the player's real max-health attribute (no overheal). Attaches to <b>any Sword style</b>.
 *
 * <p>Tier improvements (canon §6.1, in-band, PvE-only): <b>Forged</b> −1 s cooldown · <b>Tempered</b> +1 block arc
 * radius (more foes struck within the same capped total lifesteal) · <b>Masterwork</b> a clutch heal — while the owner
 * is low on HP the per-swing lifesteal cap is briefly raised and a soul-burst grants a short Regeneration.
 */
public final class SoulCleaveAbility implements Ability {

    @Override public String id() { return "soul_cleave"; }
    @Override public String displayName() { return "Soul Cleave"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    @Override public Set<WeaponStyle> supportedStyles() { return Set.of(); } // every sword style
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("soul_cleave.cooldown-ms", 7000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;              // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("soul_cleave.damage", 9.0), 18.0);
        double radius = ctx.cfgDouble("soul_cleave.radius", 4.0);
        final double arc = ctx.cfgDouble("soul_cleave.arc-degrees", 120.0);
        final double perHit = ctx.cfgDouble("soul_cleave.lifesteal-per-hit", 1.5);
        final double baseCap = ctx.cfgDouble("soul_cleave.lifesteal-cap", 6.0);
        if (ctx.atLeast(WeaponTier.TEMPERED)) radius += 1.0;                 // Tempered: +1 block arc radius

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // Masterwork clutch: while low on HP, the per-swing lifesteal cap is briefly raised (a soul-burst heal).
        final AttributeInstance maxAttr = player.getAttribute(Attribute.MAX_HEALTH);
        final double maxHp = maxAttr != null ? maxAttr.getValue() : 20.0;
        final boolean clutch = ctx.atLeast(WeaponTier.MASTERWORK) && player.getHealth() < maxHp * 0.4;
        final double lifestealCap = clutch ? baseCap * 2.0 : baseCap;

        // ---- targeting: the same flattened frontal arc Cleave uses, so the damage matches the visible sweep ----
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
            ctx.abilityBurst(400, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    // a soul torn loose from each cut foe
                    Location soul = t.getLocation().add(0, 1.0, 0);
                    vfx.impactBurst(soul, Particle.SOUL, 6, 0.25, 0.02);
                    vfx.impactBurst(soul, Particle.SCULK_SOUL, 4, 0.2, 0.01);
                }
            });
            // Lifesteal: accumulate per foe, capped per swing, then clamp to max health (never overheal).
            double heal = Math.min(targets.size() * perHit, lifestealCap);
            if (heal > 0) {
                double newHp = Math.min(maxHp, player.getHealth() + heal);
                if (newHp > player.getHealth()) player.setHealth(Math.max(0.0, newHp));
                Location self = player.getLocation().add(0, 1.0, 0);
                vfx.impactBurst(self, Particle.HEART, 3, 0.3, 0.0);
                vfx.impactBurst(self, Particle.SCULK_CHARGE_POP, 8, 0.35, 0.05);
                vfx.playSignature(player.getLocation(),
                        new SoundLayer(Sound.ENTITY_ALLAY_ITEM_TAKEN, 0.7f, 0.8f, 0),
                        new SoundLayer(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.5f, 1.4f, 1));
            }
            if (clutch) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 40, 0, false, true)); // soul-burst
                vfx.impactBurst(player.getLocation().add(0, 1.0, 0), Particle.SOUL_FIRE_FLAME, 16, 0.4, 0.03);
            }
        }

        // ---- signature VFX: a soul-cyan crescent that trails spectral souls, distinct from Cleave's white sweep ----
        Color soulCyan = Color.fromRGB(120, 230, 225);
        vfx.travelingCrescent(player.getEyeLocation().subtract(0, 0.4, 0), look, radius, arc, 7, soulCyan, 1.5f,
                front -> front.getWorld().spawnParticle(Particle.SCULK_SOUL, front, 1, 0.05, 0.05, 0.05, 0.0));
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.BLOCK_SCULK_CATALYST_BLOOM, 0.9f, 0.8f, 0),
                new SoundLayer(Sound.ENTITY_VEX_CHARGE, 0.7f, 0.7f, 0),
                new SoundLayer(Sound.ENTITY_WITHER_SHOOT, 0.35f, 1.6f, 1));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(120, 230, 225);
    }
}
