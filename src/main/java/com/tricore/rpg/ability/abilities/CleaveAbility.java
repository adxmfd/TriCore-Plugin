package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.vfx.AbilityVfxService.SoundLayer;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Color;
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
 * <b>Cleave</b> — a visible forward-travelling crescent slash that cuts every mob in its arc (REDESIGN §R2.6 §9).
 * <b>PvE-only</b>, dealt in one sanctioned window so the multi-target hit never trips Watchdog kill-aura.
 *
 * <p>The crescent's geometry is the whole point of the style system: <b>Standard</b> = a medium crescent;
 * <b>Longsword</b> = longer &amp; narrower (a directional thrust-slash); <b>Greatsword</b> = a huge, wide, slow
 * crescent; <b>Katana</b> = an extremely fast thin slash followed by a delayed second cut. <b>Dagger</b> is
 * incompatible (it gets Sunder's fast precision variant instead).
 */
public final class CleaveAbility implements Ability {

    @Override public String id() { return "cleave"; }
    @Override public String displayName() { return "Cleave"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    @Override public Set<WeaponStyle> supportedStyles() {
        // A broad slash for the standard/reach/heavy swords. Dagger uses Fan of Knives; Katana uses Iaijutsu.
        return Set.of(WeaponStyle.STANDARD_SWORD, WeaponStyle.LONGSWORD, WeaponStyle.GREATSWORD);
    }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("cleave.cooldown-ms", 4000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000; // Forged: −1s cooldown (tomes.md §5)
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final double baseDamage = Math.min(ctx.cfgDouble("cleave.damage", 8.0), 18.0);
        final double baseRadius = ctx.cfgDouble("cleave.radius", 4.0);
        final double baseArc = ctx.cfgDouble("cleave.arc-degrees", 120.0);

        WeaponStyle style = ctx.style() == null ? WeaponStyle.STANDARD_SWORD : ctx.style();

        // Per-style crescent shape (radius, arc, travel ticks, dust size).
        double radius, arc, size;
        int ticks;
        switch (style) {
            case LONGSWORD -> { radius = baseRadius + 1.5; arc = Math.max(50, baseArc - 50); ticks = 6; size = 1.2f; }
            case GREATSWORD -> { radius = baseRadius + 1.0; arc = Math.min(170, baseArc + 40); ticks = 9; size = 2.0f; }
            default -> { radius = baseRadius; arc = baseArc; ticks = 6; size = 1.3f; }
        }
        if (ctx.atLeast(WeaponTier.TEMPERED)) radius += 1.0;                 // Tempered: +1 block arc width
        boolean slowOnHit = ctx.atLeast(WeaponTier.MASTERWORK);              // Masterwork: cleaved foes briefly Slowed

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        Color slash = Color.fromRGB(224, 240, 255);
        doCut(ctx, radius, arc, baseDamage, (float) size, ticks, slash, slowOnHit);
    }

    /** One crescent: compute arc targets, deal damage in a window, and draw the travelling slash. */
    private void doCut(AbilityContext ctx, double radius, double arcDeg, double damage, float size, int ticks,
                       Color color, boolean slowOnHit) {
        Player player = ctx.player();
        // Target on the SAME horizontal plane the crescent VFX is drawn on (travelingCrescent flattens its dir),
        // so the damage cone matches the visible slash and doesn't tilt off-plane when looking up/down.
        Vector look = ctx.horizontalLook();
        double r2 = radius * radius;
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(player.getLocation().toVector()).setY(0);
            double d2 = to.lengthSquared();
            if (d2 > r2) continue;
            if (d2 < 1.0e-6 || Math.toDegrees(look.angle(to)) <= arcDeg / 2.0) targets.add((LivingEntity) e);
        }
        if (!targets.isEmpty()) {
            ctx.abilityBurst(400, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, Math.min(damage, 18.0));
                    if (slowOnHit) t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 15, 0, false, true));
                }
            });
        }
        // A bright sweep rides the leading edge of the travelling crescent so the slash reads clearly through mobs.
        ctx.vfx().travelingCrescent(player.getEyeLocation().subtract(0, 0.4, 0), look, radius, arcDeg, ticks, color, size,
                front -> front.getWorld().spawnParticle(Particle.SWEEP_ATTACK, front, 1, 0, 0, 0, 0));
        ctx.vfx().playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 0.9f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_THROW, 0.5f, 1.2f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(224, 240, 255);
    }
}
