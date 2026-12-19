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
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Armor Shred</b> (canon {@code tome_armorshred}) — an <b>AXE</b> Tome (tomes.md §5). A heavy frontal chop that not
 * only hits the mobs in a short cone but <b>rends their armour</b>: each struck mob receives a temporary negative
 * modifier on its {@link Attribute#ARMOR} so it takes more damage from everyone for a short window (a mob debuff, not a
 * self-buff — the party-damage design in tomes.md §5). <b>PvE-only</b>: targets are filtered through
 * {@link PvpPolicy#eligibleTarget}, and the shred is never applied to a player; the chop damage is dealt inside one
 * sanctioned window (spine §3.0) so the multi-target hit never trips Watchdog.
 *
 * <p>The shred is a <b>transient</b> {@link AttributeModifier} keyed by a stable {@link NamespacedKey}, so a re-cast on
 * the same mob refreshes (never duplicates) it, it never persists across a restart, and it is removed after its duration
 * via {@link AbilityVfxService#later}. Mobs without an ARMOR attribute simply take the raw hit — the ability is a no-op
 * on the shred for them, never an error.
 */
public final class ArmorShredAbility implements Ability {

    /** Stable key for the temporary ARMOR-reduction modifier, so a re-cast refreshes it and cleanup is unambiguous. */
    private static final NamespacedKey SHRED_KEY = new NamespacedKey("tricore", "ability_armor_shred");

    @Override public String id() { return "armor_shred"; }
    @Override public String displayName() { return "Armor Shred"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.AXE); }
    // supportedStyles() empty → any axe (axes have no Weapon Styles yet).
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        // Tier improvements (tomes.md §5): Forged −1s cd · Tempered stronger + longer shred · Masterwork adds Weakness.
        long cooldownMs = Math.max(500, ctx.cfgLong("armor_shred.cooldown-ms", 10000)
                - (ctx.atLeast(WeaponTier.FORGED) ? 1000 : 0));
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("armor_shred.damage", 8.0), 18.0);
        final double range = ctx.cfgDouble("armor_shred.range", 3.5);
        final double arc = ctx.cfgDouble("armor_shred.arc-degrees", 90.0);

        double reduction = ctx.cfgDouble("armor_shred.armor-reduction", 8.0);
        int shredTicks = (int) Math.max(1, ctx.cfgLong("armor_shred.duration-ticks", 120));
        if (ctx.atLeast(WeaponTier.TEMPERED)) { reduction += 4.0; shredTicks += 60; } // stronger + longer shred
        final boolean weaken = ctx.atLeast(WeaponTier.MASTERWORK);                     // also cripples the mob
        final double shred = reduction;
        final int duration = shredTicks;

        // Frontal cone selection on the ground plane (same geometry as Cleave).
        Vector look = ctx.horizontalLook();
        double r2 = range * range;
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            Vector to = e.getLocation().toVector().subtract(player.getLocation().toVector()).setY(0);
            double d2 = to.lengthSquared();
            if (d2 > r2) continue;
            if (d2 < 1.0e-6 || Math.toDegrees(look.angle(to)) <= arc / 2.0) targets.add((LivingEntity) e);
        }

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        if (!targets.isEmpty()) {
            ctx.abilityBurst(400, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    applyShred(vfx, t, shred, duration);
                    if (weaken) t.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, duration, 0, false, true));
                }
            });
        }

        // Heavy chop spectacle: a rending frontal arc of sparks + a metallic rip.
        Location base = player.getLocation();
        for (Vector o : AbilityVfxService.arcOffsets(look, range * 0.75, arc, 9)) {
            vfx.dustBurst(base.clone().add(o.getX(), 1.0, o.getZ()), Color.fromRGB(210, 190, 120), 1.3f, 4, 0.15);
        }
        vfx.impactBurst(player.getEyeLocation().add(look.clone().multiply(1.5)), Particle.CRIT, 20, 0.5, 0.1);
        vfx.playSignature(base,
                new SoundLayer(Sound.ITEM_TRIDENT_RETURN, 0.8f, 0.7f, 0),
                new SoundLayer(Sound.ENTITY_IRON_GOLEM_ATTACK, 0.7f, 1.2f, 0));
    }

    /** Add (or refresh) a temporary negative ARMOR modifier so the mob takes more damage briefly, then remove it. */
    private void applyShred(AbilityVfxService vfx, LivingEntity mob, double reduction, int ticks) {
        AttributeInstance armor = mob.getAttribute(Attribute.ARMOR);
        if (armor == null) return;                                    // mob has no armour attribute — the raw hit still landed
        if (armor.getModifier(SHRED_KEY) != null) armor.removeModifier(SHRED_KEY); // refresh: never duplicate the key
        armor.addTransientModifier(new AttributeModifier(SHRED_KEY, -Math.abs(reduction),
                AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        vfx.later(ticks, () -> {
            if (!mob.isValid() || mob.isDead()) return;
            AttributeInstance a = mob.getAttribute(Attribute.ARMOR);
            if (a != null && a.getModifier(SHRED_KEY) != null) a.removeModifier(SHRED_KEY);
        });
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(210, 190, 120);
    }
}
