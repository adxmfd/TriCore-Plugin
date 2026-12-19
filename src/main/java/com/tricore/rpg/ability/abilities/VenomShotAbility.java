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
 * <b>Venom Shot</b> (canon {@code tome_venom}) — on a fully-charged release the bow's normal (vanilla) arrow still
 * fires and works in PvP; Venom Shot adds one venom-tipped arrow that applies <b>stacking Poison</b> to the struck
 * mob (canon/tomes.md §5). The arrow is tagged with this ability's id + a {@code venom_ticks} rider; the shared
 * {@code RpgDamageListener} venom mechanism sets its per-hit damage, makes it inert vs players (PvE-only), and stacks
 * the Poison (amplifier up to 3, duration = the tagged ticks) — this ability builds NO poison logic of its own.
 * Fired from {@code BowAbilityListener} on a fully-drawn {@code EntityShootBowEvent}; anti-cheat SAFE.
 *
 * <p>Style-agnostic by design: the identity is the venom rider, not a fan shape — every bow style shoots the same
 * poison arrow. Tier improvements: Forged −1s cooldown · Tempered longer venom duration · Masterwork looses a
 * second venom arrow.
 */
public final class VenomShotAbility implements Ability {

    private static final double ARROW_SPEED = 2.8;

    private final ItemKeys keys;

    public VenomShotAbility(ItemKeys keys) {
        this.keys = keys;
    }

    @Override public String id() { return "venom_shot"; }
    @Override public String displayName() { return "Venom Shot"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.BOW); }
    // supportedStyles() empty → every BOW style.
    @Override public Trigger trigger() { return Trigger.BOW_FULL_DRAW; }

    @Override
    public void run(AbilityContext ctx) {
        final Player p = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();

        double baseDamage = Math.min(ctx.cfgDouble("venom_shot.arrow-damage", 5.0), 18.0);
        int baseVenom = Math.max(1, ctx.cfgInt("venom_shot.venom-ticks", 80));
        long baseCd = ctx.cfgLong("venom_shot.cooldown-ms", 6000);

        // Tier improvements (canon/tomes.md §5 tome_venom): Forged −1s cd · Tempered +venom duration ·
        // Masterwork looses 2 venom arrows. (The Poison stack CAP is fixed at 3 in the shared listener.)
        int venomTicks = baseVenom + (ctx.atLeast(WeaponTier.TEMPERED) ? 40 : 0);
        int shots = ctx.atLeast(WeaponTier.MASTERWORK) ? 2 : 1;
        long cooldownMs = Math.max(2000, baseCd - (ctx.atLeast(WeaponTier.FORGED) ? 1000 : 0));

        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }

        Color tracer = Color.fromRGB(120, 220, 90); // toxic green
        Vector base = p.getEyeLocation().getDirection().normalize();
        double spreadDeg = shots > 1 ? 5.0 : 0.0;
        for (int i = 0; i < shots; i++) {
            double angle = shots == 1 ? 0.0 : Math.toRadians(spreadDeg) * (i == 0 ? -1 : 1);
            Vector dir = rotateYaw(base, angle).multiply(ARROW_SPEED);
            Arrow arrow = p.launchProjectile(Arrow.class, dir); // shooter = the player
            arrow.setCritical(false);
            arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            arrow.setDamage(baseDamage); // fallback; RpgDamageListener sets the exact per-shot amount on hit
            // Tag as an RPG ability arrow (damage + PvE-only) AND with the venom rider (stacking Poison on a mob).
            arrow.getPersistentDataContainer().set(keys.abilityId, PersistentDataType.STRING, id());
            arrow.getPersistentDataContainer().set(keys.data("venom_ticks"), PersistentDataType.INTEGER, venomTicks);
            vfx.projectileTrail(arrow, tracer, 0.9f, 60);
        }

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);
        vfx.dustBurst(p.getEyeLocation(), tracer, 1.1f, 8, 0.2);
        vfx.playSignature(p.getLocation(),
                new SoundLayer(Sound.ENTITY_ARROW_SHOOT, 1.0f, 0.9f, 0),
                new SoundLayer(Sound.ENTITY_SPIDER_AMBIENT, 0.6f, 1.4f, 0));
    }

    /** Rotate a vector about the Y axis by {@code a} radians (offset the Masterwork second arrow). */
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
