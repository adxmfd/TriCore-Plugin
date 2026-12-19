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
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Skewering Line</b> — the <b>Trident</b> reach Tome (REDESIGN §R5, {@code tomes.md} §5 {@code tome_skewer}). A
 * committed forward <em>lunge</em> drives the trident straight ahead, skewering every foe on the line — the same
 * pierce fantasy as the Longsword's Piercing Line, but a trident thrust with <b>longer reach</b>. <b>Trident-only</b>
 * and <b>PvE-only</b>; every foe on the line is struck in one sanctioned window; per-target damage ≤18.
 *
 * <p>Activation is <b>SNEAK + right-click</b> so a plain right-click leaves the vanilla trident throw untouched
 * (the dispatcher only cancels the interaction while sneaking). This does not reimplement the vanilla trident
 * enchants (Riptide/Loyalty/Channeling/Impaling) — it is a distinct melee lunge.
 *
 * <p>Tier improvements ({@code tomes.md} §5): <b>Forged</b> +1 block length · <b>Tempered</b> +width and +damage
 * (a heftier skewer) · <b>Masterwork</b> the skewered foes are softly pulled in toward the player.
 */
public final class SkewerAbility implements Ability {

    @Override public String id() { return "skewer"; }
    @Override public String displayName() { return "Skewering Line"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.TRIDENT); }
    @Override public Trigger trigger() { return Trigger.SNEAK_RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("skewer.cooldown-ms", 6000);
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final boolean tempered = ctx.atLeast(WeaponTier.TEMPERED);
        final double damage = Math.min(ctx.cfgDouble("skewer.damage", 10.0) + (tempered ? 2.0 : 0.0), 18.0);
        final double range = ctx.cfgDouble("skewer.range", 7.0) + (ctx.atLeast(WeaponTier.FORGED) ? 1.0 : 0.0);
        final double width = ctx.cfgDouble("skewer.width", 1.3) + (tempered ? 0.4 : 0.0);
        final boolean pull = ctx.atLeast(WeaponTier.MASTERWORK);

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
            final Vector pullTo = player.getLocation().toVector();
            ctx.abilityBurst(300, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    if (pull) {
                        Vector v = pullTo.clone().subtract(t.getLocation().toVector()).setY(0);
                        if (v.lengthSquared() > 1.0e-4) t.setVelocity(v.normalize().multiply(0.55).setY(0.15));
                    }
                    vfx.impactBurst(t.getLocation().add(0, 1.0, 0), Particle.CRIT, 6, 0.25, 0.05);
                }
            });
        }

        // A long trident lunge — an aqua-steel spear line driven straight forward, pierce spray at its tip.
        Location eye = player.getEyeLocation().subtract(0, 0.2, 0);
        Location end = eye.clone().add(look.clone().multiply(range));
        Color aquaSteel = Color.fromRGB(120, 200, 220);
        vfx.beam(eye, end, aquaSteel, 1.3f, 0.3);
        vfx.impactBurst(end, Particle.SPLASH, 8, 0.2, 0.05);
        vfx.impactBurst(end, Particle.SWEEP_ATTACK, 1, 0, 0);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ITEM_TRIDENT_THROW, 0.9f, 1.0f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_HIT, 0.7f, 1.2f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(120, 200, 220);
    }
}
