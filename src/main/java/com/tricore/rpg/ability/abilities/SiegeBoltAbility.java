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
 * <b>Siege Bolt</b> — on a crossbow release, the vanilla bolt still fires and works in PvP; Siege Bolt adds ONE
 * heavy, fast, high-pierce bolt driven straight down the aim line (R5) — an anti-line / anti-boss round, the
 * counterpoint to {@link ScatterboltAbility}'s spread. The extra bolt is <b>PvE-only</b> (tagged with this ability's
 * id; {@code RpgDamageListener} sets its damage and makes it inert vs players). Fired from
 * {@code CrossbowAbilityListener} on a released bolt ({@code ProjectileLaunchEvent}); the launched bolt is tagged so
 * the dispatcher skips it (no recursion) and MULTISHOT collapses to one activation via the cooldown gate (gated
 * FIRST). Anti-cheat SAFE — the projectile is untracked; the cooldown is the rate limiter.
 */
public final class SiegeBoltAbility implements Ability {

    private final ItemKeys keys;

    public SiegeBoltAbility(ItemKeys keys) {
        this.keys = keys;
    }

    @Override public String id() { return "siege_bolt"; }
    @Override public String displayName() { return "Siege Bolt"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.CROSSBOW); }
    // supportedStyles() empty → every Crossbow style.
    @Override public Trigger trigger() { return Trigger.CROSSBOW_SHOOT; }

    @Override
    public void run(AbilityContext ctx) {
        final Player p = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();

        int pierce = Math.max(0, ctx.cfgInt("siege_bolt.pierce", 5));
        double speed = ctx.cfgDouble("siege_bolt.arrow-speed", 3.6);
        double damage = Math.min(ctx.cfgDouble("siege_bolt.arrow-damage", 14.0), 18.0);
        long baseCd = ctx.cfgLong("siege_bolt.cooldown-ms", 7000);

        // Tier improvements (tomes.md §5): Forged −1s cd · Tempered +damage/+pierce · Masterwork marks struck mobs.
        if (ctx.atLeast(WeaponTier.TEMPERED)) {
            damage = Math.min(18.0, damage + 3.0);
            pierce += 2;
        }
        final boolean mark = ctx.atLeast(WeaponTier.MASTERWORK);
        long cooldownMs = Math.max(2000, baseCd - (ctx.atLeast(WeaponTier.FORGED) ? 1000 : 0));

        // Gate FIRST — MULTISHOT can invoke this up to 3x per shot; one activation only.
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }

        Color tracer = Color.fromRGB(120, 200, 255);
        Vector dir = p.getEyeLocation().getDirection().normalize().multiply(speed);
        Arrow bolt = p.launchProjectile(Arrow.class, dir); // shooter = the player
        bolt.setCritical(false);
        bolt.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        bolt.setDamage(damage); // fallback; RpgDamageListener sets the exact per-shot amount on hit
        bolt.setPierceLevel(pierce);
        // Tag as an RPG ability arrow → RpgDamageListener sets its damage + makes it inert vs players (PvE-only),
        // and CrossbowAbilityListener skips it (no re-triggering this ability).
        bolt.getPersistentDataContainer().set(keys.abilityId, PersistentDataType.STRING, id());
        // Tempered's +damage lands through the flagged per-arrow damage override (deliverable D); harmless if absent.
        bolt.getPersistentDataContainer().set(keys.data("arrow_damage"), PersistentDataType.DOUBLE, damage);
        // Masterwork: a marked bolt tags every struck mob with Glowing (shared volley_mark path in RpgDamageListener).
        if (mark) bolt.getPersistentDataContainer().set(keys.data("volley_mark"), PersistentDataType.BYTE, (byte) 1);
        vfx.projectileTrail(bolt, tracer, 1.6f, 100);

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);
        vfx.dustBurst(p.getEyeLocation(), tracer, 1.6f, 8, 0.2); // heavy muzzle flash
        vfx.playSignature(p.getLocation(),
                new SoundLayer(Sound.ITEM_CROSSBOW_SHOOT, 1.0f, 0.6f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_THROW, 0.6f, 0.8f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(120, 200, 255);
    }
}
