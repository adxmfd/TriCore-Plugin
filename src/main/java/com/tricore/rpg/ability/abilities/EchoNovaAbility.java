package com.tricore.rpg.ability.abilities;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.style.WeaponStyle;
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
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>Echo Nova</b> — the baked mechanic of the <b>Reliquary of the Hollow</b> Boss Unique
 * ({@code bossunique_hollow}, boss-uniques Phase 10 §3.4). A single, strong, readable <b>sonic pulse</b> around the
 * wielder: every mob in range is struck for a solid burst in ONE sanctioned {@link AbilityContext#abilityBurst}
 * (spine §3.0) and briefly blinded by <b>Darkness</b>, wrapped in a warden-sonic ring/impact. The caster twin of the
 * martial {@link ForgeWardAbility} ember pulse — but a one-shot nova rather than a stance.
 *
 * <p><b>PvE-only</b> ({@link PvpPolicy#eligibleTarget}): the pulse never touches a player. The per-hit is clamped to
 * the spine §3 <b>≤18</b> ceiling. A Boss Unique is <b>not tiered</b>, so there is no Forged/Tempered/Masterwork
 * branching here. It accepts <b>any Sword style</b> ({@code supportedStyles()} empty); the Reliquary is minted on a
 * {@code DIAMOND_SWORD} carrying its own {@link WeaponStyle#HOLLOW_RELIQUARY} caster style (a sword right-click has no
 * vanilla side effect), dispatched RIGHT_CLICK by {@code WeaponInteractionListener} exactly like
 * {@link SoulHarvestAbility}.
 */
public final class EchoNovaAbility implements Ability {

    @Override public String id() { return "echo_nova"; }
    @Override public String displayName() { return "Echo Nova"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.SWORD); }
    @Override public Set<WeaponStyle> supportedStyles() { return Set.of(); } // every sword style
    @Override public Trigger trigger() { return Trigger.RIGHT_CLICK; }

    @Override
    public void run(AbilityContext ctx) {
        long cooldownMs = ctx.cfgLong("echo_nova.cooldown-ms", 35000);
        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }
        final Player player = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        final double damage = Math.min(ctx.cfgDouble("echo_nova.damage", 10.0), 18.0);
        final double radius = Math.min(9.0, ctx.cfgDouble("echo_nova.radius", 6.0));
        final int darknessTicks = Math.max(0, ctx.cfgInt("echo_nova.darkness-ticks", 60));

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);

        // ---- gather every eligible mob inside the sphere (PvE-only) ----
        final double r2 = radius * radius;
        final Vector origin = player.getLocation().toVector();
        List<LivingEntity> targets = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!PvpPolicy.eligibleTarget(e)) continue;
            if (e.getLocation().toVector().subtract(origin).lengthSquared() <= r2) targets.add((LivingEntity) e);
        }

        // ---- one strong sanctioned pulse: burst damage + brief Darkness (all in one window, spine §3.0) ----
        if (!targets.isEmpty()) {
            ctx.abilityBurst(400, () -> {
                for (LivingEntity t : targets) {
                    ctx.hit(t, damage);
                    if (darknessTicks > 0) {
                        t.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, darknessTicks, 0, false, true));
                    }
                    Location soul = t.getLocation().add(0, 1.0, 0);
                    vfx.impactBurst(soul, Particle.SONIC_BOOM, 1, 0.0, 0.0);
                    vfx.impactBurst(soul, Particle.SCULK_SOUL, 6, 0.25, 0.02);
                }
            });
        }

        // ---- signature VFX: a twin sonic ring + warden boom (echo-violet #B08FE3) ----
        final Color echoViolet = Color.fromRGB(176, 143, 227);
        Location center = player.getLocation().add(0, 0.2, 0);
        vfx.ring(center, radius, 40, echoViolet, 1.8f);
        vfx.ring(center, radius * 0.6, 28, echoViolet, 1.4f);
        vfx.dustBurst(player.getLocation().add(0, 1.0, 0), echoViolet, 1.6f, 30, 0.6);
        vfx.impactBurst(player.getEyeLocation(), Particle.SONIC_BOOM, 1, 0.0, 0.0);
        vfx.playSignature(player.getLocation(),
                new SoundLayer(Sound.ENTITY_WARDEN_SONIC_BOOM, 1.0f, 0.9f, 0),
                new SoundLayer(Sound.BLOCK_SCULK_CATALYST_BLOOM, 0.9f, 0.7f, 0),
                new SoundLayer(Sound.ENTITY_VEX_CHARGE, 0.7f, 0.7f, 2));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(176, 143, 227);
    }
}
