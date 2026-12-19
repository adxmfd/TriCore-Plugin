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
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Set;

/**
 * <b>Shadowstep</b> — the <b>Dagger</b> mobility Tome (REDESIGN §R3). A short shadow-blink that <b>deliberately creates
 * a backstab opportunity</b>: aim at a mob and Shadowstep drops you into its rear arc; with no target it is a plain
 * forward blink (mobility/escape). It pairs with the inherent Dagger {@link com.tricore.rpg.combat.BackstabListener}
 * Backstab — the blink positions you, your next real swing gets the ×1.5. The blink itself deals <b>no</b> damage (it
 * does not synthetically "opt into" backstab; it sets up a genuine melee one).
 *
 * <p>PvE-respecting: it only homes behind an eligible <b>mob</b> — aimed at a player (or nothing), it is just a forward
 * blink, so it never repositions around a player as an offensive tool. Watchdog-safe: a teleport-blink rides the auto
 * grace window, and {@code launchGrace} is armed as well so the landing is never read as flight. Dagger-only.
 */
public final class ShadowstepAbility implements Ability {

    @Override public String id() { return "shadowstep"; }
    @Override public String displayName() { return "Shadowstep"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    @Override public Set<WeaponStyle> supportedStyles() { return Set.of(WeaponStyle.DAGGER); }
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        // Tier improvements (tomes.md §5): Forged −1.5s cd · Tempered +1 range · Masterwork post-blink de-aggro.
        double range = ctx.cfgDouble("shadowstep.range", 6.0) + (ctx.atLeast(WeaponTier.TEMPERED) ? 1.0 : 0.0);
        double behindGap = ctx.cfgDouble("shadowstep.behind-gap", 1.2);
        double blink = ctx.cfgDouble("shadowstep.blink", 5.0);
        long cooldownMs = ctx.cfgLong("shadowstep.cooldown-ms", 7000);
        if (ctx.atLeast(WeaponTier.FORGED)) cooldownMs -= 1500;

        // Prefer appearing behind the mob you're aiming at; else a plain forward blink.
        Location dest = null;
        LivingEntity target = null;
        RayTraceResult ray = player.rayTraceEntities((int) Math.ceil(range));
        if (ray != null && ray.getHitEntity() instanceof LivingEntity le && PvpPolicy.eligibleTarget(le)) {
            double yaw = Math.toRadians(le.getLocation().getYaw());
            Vector facing = new Vector(-Math.sin(yaw), 0, Math.cos(yaw)); // the mob's own horizontal facing
            Location behind = le.getLocation().subtract(facing.multiply(behindGap));
            dest = safeSpot(behind);
            if (dest != null) target = le;
        }
        if (dest == null) {
            Location cand = player.getLocation().add(ctx.horizontalLook().multiply(blink));
            dest = safeSpot(cand);
        }
        if (dest == null) {
            ctx.denied("No room to Shadowstep.");
            return; // no cooldown burned on a blink that couldn't land
        }

        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        ctx.mirrorItemCooldown(cooldownMs);
        ctx.launchGrace();

        if (target != null) dest = facing(dest, target.getLocation()); // turn to face the mob you slipped behind

        Location from = player.getLocation().add(0, 1.0, 0);
        vfx.impactBurst(from, Particle.SMOKE, 24, 0.3, 0.02);
        vfx.dustBurst(from, Color.fromRGB(40, 30, 55), 1.4f, 20, 0.4);
        player.teleport(dest);
        ctx.activated(displayName(), null, null);
        // Masterwork: brief concealment — nearby mobs targeting you drop aggro, guaranteeing the backstab window.
        if (ctx.atLeast(WeaponTier.MASTERWORK)) {
            for (Entity e : dest.getWorld().getNearbyEntities(dest, 10, 6, 10)) {
                if (e instanceof Mob mob && mob.getTarget() == player) mob.setTarget(null);
            }
        }
        Location to = dest.clone().add(0, 1.0, 0);
        vfx.impactBurst(to, Particle.SMOKE, 24, 0.3, 0.02);
        vfx.impactBurst(to, Particle.PORTAL, 20, 0.4, 0.6);
        vfx.dustBurst(to, Color.fromRGB(60, 45, 80), 1.4f, 20, 0.4);
        vfx.playSignature(dest,
                new SoundLayer(Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.3f, 0),
                new SoundLayer(Sound.ITEM_TRIDENT_RETURN, 0.5f, 1.6f, 0));
    }

    /**
     * First location at/near {@code cand} that is <b>safe to land on</b>: two passable, non-hazard blocks (feet+head)
     * sitting on a <b>solid, non-hazard floor</b>. Scans small vertical nudges. Returns null if none — so a blink over
     * the void, over lava, off a ledge, or into a wall is <b>refused</b> (no cooldown burned, no teleport) rather than
     * dropping the player to their death. (Fixes the R3 review: {@code isPassable()} alone is true for air over the
     * void and for lava, so a bare feet+head check would happily teleport a player into either.)
     */
    private static Location safeSpot(Location cand) {
        if (cand == null || cand.getWorld() == null) return null;
        for (int dy : new int[]{0, -1, 1, -2, -3}) {
            Location feet = cand.clone().add(0, dy, 0);
            Block feetBlock = feet.getBlock();
            Block headBlock = feet.clone().add(0, 1, 0).getBlock();
            Block floor = feet.clone().subtract(0, 1, 0).getBlock();
            if (!feetBlock.isPassable() || !headBlock.isPassable()) continue;   // the player must fit
            if (isUnsafe(feetBlock) || isUnsafe(headBlock)) continue;           // no lava/fire in the body
            if (floor.isPassable() || isUnsafe(floor)) continue;               // must have a SOLID, non-hazard floor
            return feet;
        }
        return null;
    }

    /** A block that would hurt/kill on contact — never blink a player into or onto one. */
    private static boolean isUnsafe(Block b) {
        return switch (b.getType()) {
            case LAVA, FIRE, SOUL_FIRE, MAGMA_BLOCK, CACTUS, POWDER_SNOW, SWEET_BERRY_BUSH, WITHER_ROSE -> true;
            default -> false;
        };
    }

    /** {@code at}, re-oriented to look toward {@code lookAt} (so a behind-blink faces the mob). */
    private static Location facing(Location at, Location lookAt) {
        Vector dir = lookAt.toVector().subtract(at.toVector());
        if (dir.lengthSquared() < 1.0e-6) return at;
        Location l = at.clone();
        l.setDirection(dir);
        return l;
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(160, 90, 210);
    }
}
