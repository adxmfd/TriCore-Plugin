package com.tricore.rpg.ability.abilities;

import com.tricore.item.ItemKeys;
import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.vfx.AbilityVfxService;
import com.tricore.rpg.vfx.AbilityVfxService.SoundLayer;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Color;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.Set;

/**
 * <b>Volley</b> — on a fully-charged release, the bow's normal (vanilla) arrow still fires and works in PvP; Volley
 * adds a deliberate <i>fan</i> of extra arrows with visible tracers (REDESIGN §R2.6 §9). The extras are
 * <b>PvE-only</b> (tagged with this ability's id; {@code RpgDamageListener} makes them inert vs players). Fired from
 * {@code BowAbilityListener} on a fully-drawn {@code EntityShootBowEvent}; anti-cheat SAFE (projectiles are untracked;
 * the cooldown is the rate limiter).
 *
 * <p>Style variants: <b>Shortbow</b> looses more arrows in a tighter, faster rapid-fire fan; <b>Longbow</b> fires a
 * flat, fast, precise fan; <b>Greatbow</b> looses a few enormous piercing bolts with heavy tracers.
 */
public final class VolleyAbility implements Ability {

    private final ItemKeys keys;

    public VolleyAbility(ItemKeys keys) {
        this.keys = keys;
    }

    @Override public String id() { return "volley"; }
    @Override public String displayName() { return "Volley"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.BOW); }
    // supportedStyles() empty → every BOW style.
    @Override public Trigger trigger() { return Trigger.BOW_FULL_DRAW; }

    @Override
    public void run(AbilityContext ctx) {
        final Player p = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        WeaponStyle style = ctx.style() == null ? WeaponStyle.STANDARD_BOW : ctx.style();

        int baseExtra = Math.max(1, ctx.cfgInt("volley.extra-arrows", 2));
        double baseSpread = ctx.cfgDouble("volley.spread-degrees", 12.0);
        double baseSpeed = ctx.cfgDouble("volley.arrow-speed", 2.8);
        double baseDamage = Math.min(ctx.cfgDouble("volley.arrow-damage", 6.0), 18.0);
        long baseCd = ctx.cfgLong("volley.cooldown-ms", 2000);

        // Per-style fan shape (count, spread, speed, pierce, tracer size, cooldown scale).
        int extra; double spread, speed; int pierce; float trail; double cdScale;
        switch (style) {
            case SHORTBOW -> { extra = baseExtra + 2; spread = Math.max(6, baseSpread - 4); speed = baseSpeed + 0.2; pierce = 0; trail = 0.7f; cdScale = 0.6; }
            case LONGBOW -> { extra = baseExtra; spread = Math.max(5, baseSpread - 6); speed = baseSpeed + 0.6; pierce = 1; trail = 0.9f; cdScale = 1.25; }
            case GREATBOW -> { extra = baseExtra; spread = Math.max(4, baseSpread - 7); speed = baseSpeed + 0.2; pierce = 3; trail = 1.8f; cdScale = 1.5; }
            default -> { extra = baseExtra; spread = baseSpread; speed = baseSpeed; pierce = 0; trail = 0.9f; cdScale = 1.0; }
        }
        // Tier improvements (tomes.md §5): Forged +1 arrow · Tempered −1.5s cd · Masterwork marks struck foes (Glowing).
        if (ctx.atLeast(WeaponTier.FORGED)) extra += 1;
        final boolean mark = ctx.atLeast(WeaponTier.MASTERWORK);
        long cooldownMs = Math.max(200, (long) (baseCd * cdScale) - (ctx.atLeast(WeaponTier.TEMPERED) ? 1500 : 0));

        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }

        Color tracer = style == WeaponStyle.GREATBOW ? Color.fromRGB(120, 200, 255) : Color.fromRGB(190, 235, 255);
        Vector base = p.getEyeLocation().getDirection().normalize();
        for (int i = 1; i <= extra; i++) {
            double step = Math.toRadians(spread) * ((i + 1) / 2);
            double angle = (i % 2 == 0) ? step : -step;
            Vector dir = rotateYaw(base, angle).multiply(speed);

            Arrow arrow = p.launchProjectile(Arrow.class, dir); // shooter = the player
            arrow.setCritical(false);
            arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            arrow.setDamage(baseDamage); // fallback; RpgDamageListener sets the exact per-shot amount on hit
            if (pierce > 0) arrow.setPierceLevel(pierce);
            // Tag as an RPG ability arrow → RpgDamageListener sets its damage + makes it inert vs players (PvE-only).
            arrow.getPersistentDataContainer().set(keys.abilityId, PersistentDataType.STRING, id());
            if (mark) arrow.getPersistentDataContainer().set(keys.data("volley_mark"), PersistentDataType.BYTE, (byte) 1);
            vfx.projectileTrail(arrow, tracer, trail, 60); // visible trajectory
        }

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);
        vfx.dustBurst(p.getEyeLocation(), tracer, 1.2f, 8, 0.25); // a visible "loose" flash at the bow
        SoundLayer[] sig = style == WeaponStyle.GREATBOW
                ? new SoundLayer[]{new SoundLayer(Sound.ITEM_CROSSBOW_SHOOT, 1.0f, 0.6f, 0),
                                   new SoundLayer(Sound.ENTITY_ARROW_SHOOT, 1.0f, 0.7f, 0)}
                : style == WeaponStyle.SHORTBOW
                ? new SoundLayer[]{new SoundLayer(Sound.ENTITY_ARROW_SHOOT, 0.9f, 1.5f, 0),
                                   new SoundLayer(Sound.ENTITY_ARROW_SHOOT, 0.7f, 1.7f, 2)}
                : new SoundLayer[]{new SoundLayer(Sound.ENTITY_ARROW_SHOOT, 1.0f, 1.0f, 0),
                                   new SoundLayer(Sound.ITEM_TRIDENT_THROW, 0.4f, 1.4f, 0)};
        vfx.playSignature(p.getLocation(), sig);
    }

    /** Rotate a vector about the Y axis by {@code a} radians (fan the volley horizontally). */
    private static Vector rotateYaw(Vector v, double a) {
        double cos = Math.cos(a);
        double sin = Math.sin(a);
        double x = v.getX() * cos - v.getZ() * sin;
        double z = v.getX() * sin + v.getZ() * cos;
        return new Vector(x, v.getY(), z);
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(120, 200, 255);
    }
}
