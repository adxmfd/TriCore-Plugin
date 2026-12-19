package com.tricore.rpg.ability;

import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.weapon.VanillaWeaponCategory;

import java.util.Set;

/**
 * One RPG ability, keyed by its {@code ability_id} (REDESIGN-AUTHORITY §4). An ability is stateless and shared
 * across players — all per-player state (cooldowns, sanctioned windows) lives in the services reached through
 * {@link AbilityContext}. A Tome grafts an ability's id onto a compatible vanilla item; the dispatcher routes an
 * interaction to {@link #run(AbilityContext)} by reading that {@code ability_id} PDC — <b>never</b> a custom
 * weapon archetype (the pivot from the Phase-2 model).
 */
public interface Ability {

    /**
     * How the ability is activated — determines which listener invokes it. RIGHT_CLICK / SNEAK_RIGHT_CLICK are
     * dispatched by {@code WeaponInteractionListener} for ANY compatible vanilla category (so Sword/Axe/Spear melee
     * and Trident/Shield sneak-actives all route through it); BOW_FULL_DRAW via {@code BowAbilityListener};
     * MACE_SMASH via {@code MaceSmashListener}; CROSSBOW_SHOOT via {@code CrossbowAbilityListener} (R5).
     */
    enum Trigger { RIGHT_CLICK, SNEAK_RIGHT_CLICK, BOW_FULL_DRAW, MACE_SMASH, CROSSBOW_SHOOT }

    /** The {@code ability_id} the dispatcher routes on (e.g. {@code "cleave"}). */
    String id();

    /** Human display name (e.g. {@code "Cleave"}) for feedback + lore. */
    String displayName();

    /** The vanilla item categories this ability may be attached to (tome compatibility). */
    Set<VanillaWeaponCategory> categories();

    /** How this ability fires. */
    Trigger trigger();

    /**
     * PvE-only actives are inert vs players (spine §5): their synthetic damage/CC never lands on a player. Base
     * swings/shots are unaffected — this only governs the ability's own effect. Defaults true (the safe default).
     */
    default boolean pveOnly() {
        return true;
    }

    /**
     * The {@link WeaponStyle}s (REDESIGN §R2.6) this ability supports, within its {@link #categories()}. An
     * <b>empty</b> set means "every style whose base category this ability accepts" (the common case). Return a
     * specific set to <b>restrict</b> the ability to certain styles — e.g. Groundbreaker excludes the Dagger.
     */
    default Set<WeaponStyle> supportedStyles() {
        return Set.of();
    }

    /**
     * Whether this ability may fire on an item carrying {@code style}. A null style (a plain vanilla weapon with no
     * Weapon Style) is always allowed. Otherwise the style's base category must be one this ability accepts, and —
     * when {@link #supportedStyles()} is non-empty — the style must be in that set.
     */
    default boolean supportsStyle(WeaponStyle style) {
        if (style == null) return true;
        if (!categories().contains(style.baseCategory())) return false;
        Set<WeaponStyle> supported = supportedStyles();
        return supported.isEmpty() || supported.contains(style);
    }

    /**
     * Whether two copies of THIS ability may occupy both Tome slots on one weapon (R8). Defaults false: applying the
     * same Tome twice is rejected. Override to true only for an ability explicitly designed to stack with itself.
     */
    default boolean stackable() {
        return false;
    }

    /** Execute the ability for one activation. The listener has already gated hand/world/trigger/style. */
    void run(AbilityContext ctx);

    /**
     * The floating-damage-number tint for hits dealt by this ability (presentation only, {@code presentation.md}
     * §2). Lives on the ability's definition so the renderer never hardcodes a per-ability palette. {@code null}
     * means "use the default" (white number / gold crit). Ability crits keep this colour and add the crit sparkles.
     */
    default org.bukkit.Color indicatorColor() {
        return null;
    }
}
