package com.tricore.rpg.ability.abilities;

import com.tricore.item.ItemKeys;
import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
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
 * <b>Toxic Quarrel</b> (R8) — a <b>CROSSBOW</b> <b>damage-over-time</b> Tome. On a crossbow release the vanilla bolt
 * still fires and works in PvP; Toxic Quarrel adds a venom-tipped quarrel that applies <b>stacking Poison</b> to the
 * struck mob. It is the crossbow's attrition identity — the counterpart to Scatterbolt's spread and Siege Bolt's single
 * hard line. The quarrel is tagged with this ability's id + a {@code venom_ticks} rider; the shared
 * {@code RpgDamageListener} sets its per-hit damage, makes it inert vs players (PvE-only), and stacks the Poison — this
 * ability builds NO poison logic of its own.
 *
 * <p>Fired from {@code CrossbowAbilityListener} on a released bolt; the launched quarrel is tagged so the dispatcher
 * skips it (no recursion) and MULTISHOT collapses to one activation via the cooldown gate (gated FIRST). Anti-cheat
 * SAFE — the projectile is untracked; the cooldown is the rate limiter.
 *
 * <p>Tier improvements: <b>Forged</b> −1 s cooldown · <b>Tempered</b> a longer venom duration · <b>Masterwork</b> a
 * second venom quarrel.
 */
public final class ToxicQuarrelAbility implements Ability {

    private static final double BOLT_SPEED = 3.0;

    private final ItemKeys keys;

    public ToxicQuarrelAbility(ItemKeys keys) {
        this.keys = keys;
    }

    @Override public String id() { return "toxic_quarrel"; }
    @Override public String displayName() { return "Toxic Quarrel"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.CROSSBOW); }
    // supportedStyles() empty → every Crossbow style.
    @Override public Trigger trigger() { return Trigger.CROSSBOW_SHOOT; }

    @Override
    public void run(AbilityContext ctx) {
        final Player p = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();

        double damage = Math.min(ctx.cfgDouble("toxic_quarrel.arrow-damage", 6.0), 18.0);
        int venomTicks = Math.max(1, ctx.cfgInt("toxic_quarrel.venom-ticks", 100));
        long baseCd = ctx.cfgLong("toxic_quarrel.cooldown-ms", 6000);

        // Tier improvements: Forged −1s cd · Tempered +venom duration · Masterwork 2 quarrels.
        if (ctx.atLeast(WeaponTier.TEMPERED)) venomTicks += 40;
        int shots = ctx.atLeast(WeaponTier.MASTERWORK) ? 2 : 1;
        long cooldownMs = Math.max(2000, baseCd - (ctx.atLeast(WeaponTier.FORGED) ? 1000 : 0));

        // Gate FIRST — MULTISHOT can invoke this up to 3x per shot; one activation only.
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }

        Color tracer = Color.fromRGB(120, 220, 90); // toxic green
        Vector base = p.getEyeLocation().getDirection().normalize();
        double spreadDeg = shots > 1 ? 5.0 : 0.0;
        for (int i = 0; i < shots; i++) {
            double angle = shots == 1 ? 0.0 : Math.toRadians(spreadDeg) * (i == 0 ? -1 : 1);
            Vector dir = rotateYaw(base, angle).multiply(BOLT_SPEED);
            Arrow bolt = p.launchProjectile(Arrow.class, dir); // shooter = the player
            bolt.setCritical(false);
            bolt.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            bolt.setDamage(damage); // fallback; RpgDamageListener sets the exact per-shot amount on hit
            // Tag as an RPG ability arrow (damage + PvE-only), an authoritative damage override, AND the venom rider.
            bolt.getPersistentDataContainer().set(keys.abilityId, PersistentDataType.STRING, id());
            bolt.getPersistentDataContainer().set(keys.data("arrow_damage"), PersistentDataType.DOUBLE, damage);
            bolt.getPersistentDataContainer().set(keys.data("venom_ticks"), PersistentDataType.INTEGER, venomTicks);
            vfx.projectileTrail(bolt, tracer, 0.9f, 60);
        }

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);
        vfx.dustBurst(p.getEyeLocation(), tracer, 1.1f, 10, 0.25); // venom muzzle puff
        vfx.playSignature(p.getLocation(),
                new SoundLayer(Sound.ITEM_CROSSBOW_SHOOT, 1.0f, 1.0f, 0),
                new SoundLayer(Sound.ENTITY_SPIDER_AMBIENT, 0.6f, 1.3f, 0));
    }

    /** Rotate a vector about the Y axis by {@code a} radians (offset the Masterwork second quarrel). */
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
