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
import java.util.concurrent.ThreadLocalRandom;

/**
 * <b>Scatterbolt</b> — on a crossbow release, the vanilla bolt still fires and works in PvP; Scatterbolt adds a
 * shotgun <i>cone</i> of extra bolts that spray outward from the aim vector (R5). The extras are <b>PvE-only</b>
 * (each tagged with this ability's id; {@code RpgDamageListener} sets their damage and makes them inert vs players).
 * Fired from {@code CrossbowAbilityListener} on a released bolt ({@code ProjectileLaunchEvent}); the launched bolts
 * are tagged so the dispatcher skips them (no recursion) and MULTISHOT collapses to one activation via the cooldown
 * gate (gated FIRST). Anti-cheat SAFE — projectiles are untracked; the cooldown is the rate limiter.
 *
 * <p>Contrast {@link SiegeBoltAbility}: Scatterbolt is close-range crowd spread, Siege Bolt is a single hard line.
 */
public final class ScatterboltAbility implements Ability {

    private final ItemKeys keys;

    public ScatterboltAbility(ItemKeys keys) {
        this.keys = keys;
    }

    @Override public String id() { return "scatterbolt"; }
    @Override public String displayName() { return "Scatterbolt"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.CROSSBOW); }
    // supportedStyles() empty → every Crossbow style.
    @Override public Trigger trigger() { return Trigger.CROSSBOW_SHOOT; }

    @Override
    public void run(AbilityContext ctx) {
        final Player p = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();

        int extra = Math.max(1, ctx.cfgInt("scatterbolt.extra-bolts", 4));
        double spread = ctx.cfgDouble("scatterbolt.spread-degrees", 22.0);
        double speed = ctx.cfgDouble("scatterbolt.arrow-speed", 3.0);
        double damage = Math.min(ctx.cfgDouble("scatterbolt.arrow-damage", 5.0), 18.0);
        long baseCd = ctx.cfgLong("scatterbolt.cooldown-ms", 5000);

        // Tier improvements (tomes.md §5): Forged +1 bolt · Tempered −1s cd · Masterwork bolts pierce.
        if (ctx.atLeast(WeaponTier.FORGED)) extra += 1;
        int pierce = ctx.atLeast(WeaponTier.MASTERWORK) ? 1 : 0;
        long cooldownMs = Math.max(2000, baseCd - (ctx.atLeast(WeaponTier.TEMPERED) ? 1000 : 0));

        // Gate FIRST — MULTISHOT can invoke this up to 3x per shot; one activation only.
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }

        Color tracer = Color.fromRGB(255, 170, 60);
        Vector base = p.getEyeLocation().getDirection().normalize();
        double spreadRad = Math.toRadians(Math.max(0, spread));
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int i = 0; i < extra; i++) {
            Vector dir = coneSpread(base, spreadRad, rng).multiply(speed);

            Arrow bolt = p.launchProjectile(Arrow.class, dir); // shooter = the player
            bolt.setCritical(false);
            bolt.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            bolt.setDamage(damage); // fallback; RpgDamageListener sets the exact per-shot amount on hit
            if (pierce > 0) bolt.setPierceLevel(pierce);
            // Tag as an RPG ability arrow → RpgDamageListener sets its damage + makes it inert vs players (PvE-only),
            // and CrossbowAbilityListener skips it (no re-triggering this ability).
            bolt.getPersistentDataContainer().set(keys.abilityId, PersistentDataType.STRING, id());
            vfx.projectileTrail(bolt, tracer, 0.7f, 40);
        }

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);
        vfx.dustBurst(p.getEyeLocation(), tracer, 1.2f, 10, 0.3); // muzzle "spray" flash
        vfx.playSignature(p.getLocation(),
                new SoundLayer(Sound.ITEM_CROSSBOW_SHOOT, 1.0f, 1.2f, 0),
                new SoundLayer(Sound.ENTITY_ARROW_SHOOT, 0.8f, 1.6f, 0),
                new SoundLayer(Sound.ENTITY_ARROW_SHOOT, 0.6f, 1.8f, 1));
    }

    /**
     * A unit vector randomly offset from {@code base} by up to {@code maxAngleRad} — a uniform spray inside a cone.
     * Builds an orthonormal basis around {@code base} (using a reference axis that is never parallel to it) so the
     * offset works for any aim, including straight up/down.
     */
    private static Vector coneSpread(Vector base, double maxAngleRad, ThreadLocalRandom rng) {
        if (maxAngleRad <= 0) return base.clone();
        double theta = maxAngleRad * rng.nextDouble();          // polar angle off the aim
        double phi = 2 * Math.PI * rng.nextDouble();            // azimuth around the aim
        Vector w = base.clone().normalize();
        Vector ref = Math.abs(w.getY()) < 0.99 ? new Vector(0, 1, 0) : new Vector(1, 0, 0);
        Vector u = w.getCrossProduct(ref).normalize();
        Vector v = w.getCrossProduct(u).normalize();
        return w.multiply(Math.cos(theta))
                .add(u.multiply(Math.sin(theta) * Math.cos(phi)))
                .add(v.multiply(Math.sin(theta) * Math.sin(phi)))
                .normalize();
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(255, 170, 60);
    }
}
