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
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Impaler</b> — a <b>Spear</b> Tome (REDESIGN §R5 / {@code weapon-styles.md} §3.3). One decisive, committed thrust
 * driven straight down a <b>long, thin line</b>, impaling the foe it faces for heavy single-target damage — the Spear's
 * <em>reach</em> fantasy: narrow width, long range, all the force in one point rather than an arc (that is Whirl-Glaive).
 * <b>PvE-only</b>; damage is dealt in one sanctioned window; per-target damage ≤18.
 *
 * <p>This is <b>not</b> the vanilla Spear {@code LUNGE} enchant — it is a Tome-granted active with its own mechanic.
 * Tier improvements ({@code tiers.md} §4.1, authored individually): <b>Forged</b> −1 s cooldown; <b>Tempered</b> +1
 * block reach; <b>Masterwork</b> the thrust <b>pierces every foe on the line</b> (line slightly widened) and briefly
 * <b>Slows</b> them. Works on any Spear (Spear has no Weapon Styles yet — {@link #supportedStyles()} is empty).
 */
public final class ImpalerAbility implements Ability {

    @Override public String id() { return "impaler"; }
    @Override public String displayName() { return "Impaler"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SPEAR); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("impaler.cooldown-ms", 7000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1000;           // Forged: −1s cooldown
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("impaler.damage", 14.0), 18.0);
        final boolean pierce = ctx.atLeast(WeaponTier.MASTERWORK);        // Masterwork: pierce ALL on the line + Slow
        final double range = ctx.cfgDouble("impaler.range", 6.0) + (ctx.atLeast(WeaponTier.TEMPERED) ? 1.0 : 0.0);
        final double width = ctx.cfgDouble("impaler.width", 0.9) + (pierce ? 0.3 : 0.0); // widen slightly when piercing

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // Collect eligible foes standing on a long, thin line straight ahead (same line math as Piercing Line).
        Vector look = ctx.horizontalLook();
        Vector origin = player.getLocation().toVector();
        double w2 = width * width;
        List<LivingEntity> onLine = new ArrayList<>();
        LivingEntity nearest = null;
        double nearestProj = Double.MAX_VALUE;
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(origin).setY(0);
            double proj = to.dot(look);                       // distance along the thrust line
            if (proj < 0 || proj > range) continue;           // in front, within reach
            double perp2 = to.lengthSquared() - proj * proj;  // squared perpendicular distance to the line
            if (perp2 > w2) continue;
            onLine.add((LivingEntity) e);
            if (proj < nearestProj) { nearestProj = proj; nearest = (LivingEntity) e; }
        }
        // Base = impale only the FIRST (nearest) foe for heavy single-target; Masterwork = pierce the whole line.
        List<LivingEntity> targets = pierce ? onLine : (nearest == null ? List.of() : List.of(nearest));
        if (!targets.isEmpty()) {
            ctx.abilityBurst(300, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    if (pierce) t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 0, false, true));
                    vfx.impactBurst(t.getLocation().add(0, 1.0, 0), Particle.CRIT, 8, 0.25, 0.05);
                }
            });
        }

        // A single long steel lance driven forward — the reach identity, thin and decisive.
        Location eye = player.getEyeLocation().subtract(0, 0.2, 0);
        Location end = eye.clone().add(look.clone().multiply(range));
        Color steel = Color.fromRGB(190, 205, 225);
        vfx.beam(eye, end, steel, 1.1f, 0.3);
        vfx.impactBurst(end, Particle.SWEEP_ATTACK, 1, 0, 0);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_TRIDENT_THROW, 0.9f, 0.8f, 0),
                new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 1.0f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(190, 205, 225);
    }
}
