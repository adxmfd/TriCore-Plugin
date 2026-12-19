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
 * <b>Venom Volley</b> (canon {@code tome_broodmother}, the Broodmother SIGNATURE) — an AoE poison ult. On a
 * fully-charged release the bow's normal (vanilla) arrow still fires and works in PvP; Venom Volley adds a wide
 * <i>fan</i> of venom-tipped arrows, each tagged with this ability's id + a {@code venom_ticks} rider, so EVERY
 * struck mob takes <b>stacking Poison</b> (canon/tomes.md §6). All extras are PvE-only (the shared
 * {@code RpgDamageListener} sets their per-hit damage, cancels them vs players, and stacks the Poison). It builds no
 * poison logic of its own. Long cooldown — a signature crowd-control ult, not a spammable. Fired from
 * {@code BowAbilityListener} on a fully-drawn {@code EntityShootBowEvent}; anti-cheat SAFE (cooldown is the limiter).
 *
 * <p>Style variants shape the fan: <b>Shortbow</b> a tighter, denser cloud of arrows; <b>Longbow</b> a flatter,
 * precise fan with light pierce; <b>Greatbow</b> fewer but piercing venom bolts with heavy tracers.
 */
public final class VenomVolleyAbility implements Ability {

    private static final double ARROW_SPEED = 2.6;

    private final ItemKeys keys;

    public VenomVolleyAbility(ItemKeys keys) {
        this.keys = keys;
    }

    @Override public String id() { return "venom_volley"; }
    @Override public String displayName() { return "Venom Volley"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.BOW); }
    // supportedStyles() empty → every BOW style.
    @Override public Trigger trigger() { return Trigger.BOW_FULL_DRAW; }

    @Override
    public void run(AbilityContext ctx) {
        final Player p = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        WeaponStyle style = ctx.style() == null ? WeaponStyle.STANDARD_BOW : ctx.style();

        int baseExtra = Math.max(1, ctx.cfgInt("venom_volley.extra-arrows", 4));
        double baseSpread = ctx.cfgDouble("venom_volley.spread-degrees", 18.0);
        double baseDamage = Math.min(ctx.cfgDouble("venom_volley.arrow-damage", 6.0), 18.0);
        int baseVenom = Math.max(1, ctx.cfgInt("venom_volley.venom-ticks", 80));
        long baseCd = ctx.cfgLong("venom_volley.cooldown-ms", 35000);

        // Per-style fan shape (count, spread, speed, pierce, tracer size) — NEVER damage.
        int extra; double spread, speed; int pierce; float trail;
        switch (style) {
            case SHORTBOW -> { extra = baseExtra + 2; spread = Math.max(10, baseSpread - 4); speed = ARROW_SPEED + 0.2; pierce = 0; trail = 0.8f; }
            case LONGBOW -> { extra = baseExtra; spread = Math.max(8, baseSpread - 6); speed = ARROW_SPEED + 0.5; pierce = 1; trail = 0.9f; }
            case GREATBOW -> { extra = Math.max(2, baseExtra - 1); spread = Math.max(8, baseSpread - 6); speed = ARROW_SPEED; pierce = 2; trail = 1.7f; }
            default -> { extra = baseExtra; spread = baseSpread; speed = ARROW_SPEED; pierce = 0; trail = 0.9f; }
        }
        // Tier improvements (canon/tomes.md §6 tome_broodmother): Forged +1 arrow · Tempered −5s cd ·
        // Masterwork longer venom duration. (The Poison stack CAP is fixed at 3 in the shared listener.)
        if (ctx.atLeast(WeaponTier.FORGED)) extra += 1;
        int venomTicks = baseVenom + (ctx.atLeast(WeaponTier.MASTERWORK) ? 60 : 0);
        long cooldownMs = Math.max(2000, baseCd - (ctx.atLeast(WeaponTier.TEMPERED) ? 5000 : 0));

        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }

        Color tracer = Color.fromRGB(120, 220, 90); // toxic green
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
            // Tag as an RPG ability arrow (damage + PvE-only) AND with the venom rider (stacking Poison on a mob).
            arrow.getPersistentDataContainer().set(keys.abilityId, PersistentDataType.STRING, id());
            arrow.getPersistentDataContainer().set(keys.data("venom_ticks"), PersistentDataType.INTEGER, venomTicks);
            vfx.projectileTrail(arrow, tracer, trail, 60); // visible trajectory
        }

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);
        vfx.dustBurst(p.getEyeLocation(), tracer, 1.3f, 12, 0.3); // a broad venom "loose" cloud at the bow
        vfx.playSignature(p.getLocation(),
                new SoundLayer(Sound.ITEM_CROSSBOW_SHOOT, 1.0f, 0.6f, 0),
                new SoundLayer(Sound.ENTITY_ARROW_SHOOT, 1.0f, 0.8f, 0),
                new SoundLayer(Sound.ENTITY_SPIDER_AMBIENT, 0.7f, 0.8f, 2));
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
        return org.bukkit.Color.fromRGB(120, 220, 90);
    }
}
