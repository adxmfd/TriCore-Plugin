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
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;

import java.util.Set;

/**
 * <b>Sunder</b> — a single crushing strike on the mob you're facing that visibly slams it down and breaks its guard
 * (REDESIGN §R2.6 §9): a downward crush column, metallic impact, and a readable armour-break stagger (Slowness +
 * Weakness). <b>PvE-only</b> (inert vs players); dealt inside a short sanctioned window. The reference single-target
 * melee tome — compatible with <b>every</b> sword style, with distinct feels:
 *
 * <ul>
 *   <li><b>Dagger</b> — a near-instant precision strike (this is Dagger's testable combat identity).</li>
 *   <li><b>Greatsword</b> — a slow, heavy overhead crush with a big impact.</li>
 *   <li><b>Standard / Longsword / Katana</b> — a clean crushing cut in between.</li>
 * </ul>
 */
public final class SunderAbility implements Ability {

    @Override public String id() { return "sunder"; }
    @Override public String displayName() { return "Sunder"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    // supportedStyles() empty → every SWORD style (incl. Dagger + Katana).
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        WeaponStyle style = ctx.style() == null ? WeaponStyle.STANDARD_SWORD : ctx.style();

        double range = ctx.cfgDouble("sunder.range", 4.2) + (style == WeaponStyle.GREATSWORD ? 0.6 : 0);
        final double damage = Math.min(ctx.cfgDouble("sunder.damage", 16.0), 18.0);
        // Tier improvements (tomes.md §5): Forged −1.5s cd · Tempered deeper Weakness · Masterwork execute refund.
        final long cooldownMs = Math.max(500, ctx.cfgLong("sunder.cooldown-ms", 6000)
                - (ctx.atLeast(WeaponTier.FORGED) ? 1500 : 0));
        final int weaknessTicks = ctx.atLeast(WeaponTier.TEMPERED) ? 100 : 60;
        final boolean execute = ctx.atLeast(WeaponTier.MASTERWORK);

        RayTraceResult hit = player.rayTraceEntities((int) Math.ceil(range));
        if (hit == null || !(hit.getHitEntity() instanceof LivingEntity target)) return; // nothing to strike → no CD
        if (PvpPolicy.isPlayerTarget(target) || !PvpPolicy.eligibleTarget(target)) {
            ctx.denied("Sunder has no effect on players.");
            return;
        }
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // Per-style windup + weight. Dagger is fast/light; Greatsword is slow/heavy.
        boolean dagger = style == WeaponStyle.DAGGER;
        boolean katana = style == WeaponStyle.KATANA;
        boolean greatsword = style == WeaponStyle.GREATSWORD;
        int windup = dagger || katana ? 2 : (greatsword ? 9 : 5);
        float pitch = dagger ? 1.6f : (greatsword ? 0.6f : 1.0f);

        // Anticipation cue (weapon raise / dagger flick) + an incoming-crush telegraph descending onto the target.
        vfx.playSignature(player.getLocation(),
                new SoundLayer(dagger ? Sound.ITEM_TRIDENT_RETURN : Sound.ITEM_ARMOR_EQUIP_NETHERITE, 0.6f, pitch, 0));
        vfx.fallingMarker(target.getLocation().add(0, target.getHeight() * 0.5, 0),
                dagger ? 2.0 : 3.5, windup, Color.fromRGB(200, 205, 215));

        vfx.later(windup, () -> {
            if (!player.isValid() || player.isDead()) return; // caster left during windup — don't act on their behalf
            if (!target.isValid() || target.isDead()) return;
            ctx.abilityBurst(400, () -> {
                ctx.hit(target, damage);
                // Armour-break stagger — readable, PvE-only CC (Weakness deepened at Tempered+).
                target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, greatsword ? 60 : 40, 2, false, true));
                target.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, weaknessTicks, 0, false, true));
                // Masterwork: executing a low-HP foe refunds half the cooldown (execute tempo).
                if (execute && (target.isDead() || target.getHealth() < 0.30 * maxHealth(target))) {
                    ctx.refund(id(), cooldownMs / 2);
                }
            });

            Location at = target.getLocation().add(0, target.getHeight() * 0.6, 0);
            // Downward crush column + impact.
            vfx.column(at.clone().add(0, 1.6, 0), dagger ? 0.8 : 1.8, dagger ? 4 : 8, Particle.CRIT);
            vfx.impactBurst(at, Particle.CRIT, greatsword ? 40 : (dagger ? 16 : 24), 0.4, 0.15);
            vfx.dustBurst(at, Color.fromRGB(200, 205, 215), 1.4f, greatsword ? 30 : 18, 0.5); // metallic shards
            vfx.impactBurst(at, Particle.ENCHANTED_HIT, dagger ? 12 : 8, 0.3, 0.1);
            BlockData tcrack = target.getLocation().clone().subtract(0, 1, 0).getBlock().getBlockData();
            if (tcrack.getMaterial().isAir()) tcrack = Material.STONE.createBlockData();
            vfx.crackedGround(target.getLocation(), greatsword ? 3.0 : 2.0, 6, tcrack);

            SoundLayer[] sig = dagger
                    ? new SoundLayer[]{new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.6f, 0),
                                       new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.4f, 1.9f, 0)}
                    : greatsword
                    ? new SoundLayer[]{new SoundLayer(Sound.BLOCK_ANVIL_LAND, 1.0f, 0.6f, 0),
                                       new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 0.6f, 0),
                                       new SoundLayer(Sound.ENTITY_IRON_GOLEM_HURT, 0.7f, 0.7f, 0)}
                    : new SoundLayer[]{new SoundLayer(Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.0f, 0),
                                       new SoundLayer(Sound.BLOCK_ANVIL_LAND, 0.6f, 1.1f, 0)};
            vfx.playSignature(at, sig);
        });
    }

    /** The entity's max health (for the Masterwork execute threshold), falling back to current health. */
    private static double maxHealth(LivingEntity le) {
        var a = le.getAttribute(Attribute.MAX_HEALTH);
        return a != null ? a.getValue() : le.getHealth();
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(220, 140, 80);
    }
}
