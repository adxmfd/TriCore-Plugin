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
 * <b>Deadeye</b> (canon {@code tome_piercing}, BOW variant) — the precision counterpart to Volley's spread. On a
 * fully-charged release the bow's normal (vanilla) arrow still fires and works in PvP; Deadeye adds ONE flat,
 * fast, heavily-<i>piercing</i> bolt that punches straight through a whole line of mobs (REDESIGN §R2.6 §9 /
 * canon/tomes.md §5). The bolt is <b>PvE-only</b> (tagged with this ability's id; {@code RpgDamageListener} sets its
 * per-hit damage and makes it inert vs players). Fired from {@code BowAbilityListener} on a fully-drawn
 * {@code EntityShootBowEvent}; anti-cheat SAFE (projectiles are untracked; the cooldown is the rate limiter).
 *
 * <p>The bolt has its gravity disabled so it travels laser-flat — a readable, deliberate single shot, the opposite
 * feel to Volley's arcing fan. Style variants: <b>Shortbow</b> a quicker, lighter-pierce snap-shot; <b>Longbow</b> a
 * faster, precise bolt; <b>Greatbow</b> a slow, enormous bolt that pierces deeper with a heavy tracer.
 */
public final class DeadeyeAbility implements Ability {

    private final ItemKeys keys;

    public DeadeyeAbility(ItemKeys keys) {
        this.keys = keys;
    }

    @Override public String id() { return "deadeye"; }
    @Override public String displayName() { return "Deadeye"; }
    @Override public Set<VanillaWeaponCategory> categories() { return Set.of(VanillaWeaponCategory.BOW); }
    // supportedStyles() empty → every BOW style.
    @Override public Trigger trigger() { return Trigger.BOW_FULL_DRAW; }

    @Override
    public void run(AbilityContext ctx) {
        final Player p = ctx.player();
        final AbilityVfxService vfx = ctx.vfx();
        WeaponStyle style = ctx.style() == null ? WeaponStyle.STANDARD_BOW : ctx.style();

        int basePierce = Math.max(0, ctx.cfgInt("deadeye.pierce", 4));
        double baseSpeed = ctx.cfgDouble("deadeye.arrow-speed", 3.4);
        double baseDamage = Math.min(ctx.cfgDouble("deadeye.arrow-damage", 12.0), 18.0);
        long baseCd = ctx.cfgLong("deadeye.cooldown-ms", 6000);

        // Per-style bolt shape (contrast Volley's fan: this is a single flat piercing line).
        int pierce; double speed; float trail; double cdScale;
        switch (style) {
            case SHORTBOW -> { pierce = basePierce - 1; speed = baseSpeed + 0.2; trail = 0.8f; cdScale = 0.85; }
            case LONGBOW -> { pierce = basePierce; speed = baseSpeed + 0.6; trail = 1.0f; cdScale = 1.0; }
            case GREATBOW -> { pierce = basePierce + 2; speed = baseSpeed; trail = 1.8f; cdScale = 1.25; }
            default -> { pierce = basePierce; speed = baseSpeed; trail = 1.0f; cdScale = 1.0; }
        }
        // Tier improvements (canon/tomes.md §5 tome_piercing): Forged −1s cd · Tempered +1 pierce &amp; faster ·
        // Masterwork marks struck foes (Glowing — party utility, no damage amp; the shared volley_mark rider).
        if (ctx.atLeast(WeaponTier.TEMPERED)) { pierce += 1; speed += 0.4; }
        final boolean mark = ctx.atLeast(WeaponTier.MASTERWORK);
        long cooldownMs = Math.max(2000, (long) (baseCd * cdScale) - (ctx.atLeast(WeaponTier.FORGED) ? 1000 : 0));

        if (!ctx.tryUse(id(), cooldownMs)) {
            ctx.onCooldown(displayName(), id());
            return;
        }

        Color tracer = Color.fromRGB(255, 246, 176); // a bright golden precision streak
        Vector dir = p.getEyeLocation().getDirection().normalize().multiply(speed);
        Arrow arrow = p.launchProjectile(Arrow.class, dir); // shooter = the player
        arrow.setCritical(false);
        arrow.setGravity(false);                              // laser-flat: a deliberate single line-shot
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        arrow.setDamage(baseDamage);                          // fallback; RpgDamageListener sets the exact on-hit amount
        arrow.setPierceLevel(Math.max(0, pierce));            // punch through a whole line of mobs
        // Tag as an RPG ability arrow → RpgDamageListener sets its damage + makes it inert vs players (PvE-only).
        arrow.getPersistentDataContainer().set(keys.abilityId, PersistentDataType.STRING, id());
        if (mark) arrow.getPersistentDataContainer().set(keys.data("volley_mark"), PersistentDataType.BYTE, (byte) 1);
        vfx.projectileTrail(arrow, tracer, trail, 60); // visible trajectory

        ctx.mirrorItemCooldown(cooldownMs);
        ctx.activated(displayName(), null, null);
        vfx.dustBurst(p.getEyeLocation(), tracer, 1.0f, 6, 0.12); // a tight "loose" flash at the bow
        vfx.playSignature(p.getLocation(),
                new SoundLayer(Sound.ITEM_CROSSBOW_SHOOT, 1.0f, 0.5f, 0),
                new SoundLayer(Sound.ENTITY_ARROW_SHOOT, 1.0f, 1.2f, 0));
    }

    /** Floating-damage-number tint for this ability's hits (presentation only). */
    @Override
    public org.bukkit.Color indicatorColor() {
        return org.bukkit.Color.fromRGB(255, 246, 176);
    }
}
