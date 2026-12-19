package com.tricore.rpg.socket;

import org.bukkit.potion.PotionEffectType;

/**
 * One <b>set-bonus threshold</b> of an {@link RuneType} (R8): "when {@code pieces}/4 worn armour pieces carry this
 * rune, {@code trigger} fires {@code effect}". A rune declares one or more of these (some 1/4, some 2/4 … some
 * multi), and {@link RuneEffectService} interprets a bounded set of ({@link Trigger}, {@link Effect}) pairs so all
 * runes share one PvE-only, re-entrancy-guarded, cooldown-keyed execution path (no bespoke per-rune classes).
 *
 * <p>Every effect is <b>PvE-only</b> (never procs from/against players, a player's own summons, or passive mobs; never
 * from synthetic/recursive damage) and, for proc-y effects, throttled by {@link #cooldownMs} keyed per player + rune +
 * threshold (that cooldown persists across armour swaps AND across a relog — it lives in RAM, dropped only on module
 * disable / server restart, never on quit or unequip).
 */
public record RuneThreshold(int pieces, Trigger trigger, Effect effect,
                            double magnitude, double radius, double hpFraction,
                            PotionEffectType potion, int potionDuration, int potionAmplifier,
                            long cooldownMs, String hint) {

    /** What real, non-synthetic event drives this threshold. */
    public enum Trigger {
        /** The wielder melee-hits a hostile mob. */ MELEE_HIT,
        /** The wielder's projectile hits a hostile mob. */ PROJECTILE_HIT,
        /** Either melee or projectile hit on a hostile mob. */ ANY_HIT,
        /** The wielder kills a hostile mob. */ KILL,
        /** The wielder is hit by a hostile mob (or its projectile). */ TAKE_MOB_DAMAGE,
        /** Continuous while worn (re-applied by the ticker). */ PASSIVE
    }

    /** What the threshold does (all magnitudes small + capped; see the roster). */
    public enum Effect {
        /** Heal the wielder by {@code magnitude} × the damage just dealt. */ LIFESTEAL,
        /** Heal the wielder by a flat {@code magnitude} health. */ HEAL_SELF,
        /** Deal {@code magnitude} extra (sanctioned, guarded) damage to the mob hit. */ BONUS_DAMAGE,
        /** Deal {@code magnitude} damage to every hostile mob within {@code radius} of the mob hit / killed. */ NOVA_DAMAGE,
        /** Deal {@code magnitude} damage to one OTHER hostile mob within {@code radius}. */ CHAIN_DAMAGE,
        /** Apply {@code potion} to the mob hit. */ POTION_TARGET,
        /** Apply {@code potion} to the wielder. */ POTION_SELF,
        /** Re-apply an ambient {@code potion} to the wielder while worn. */ PASSIVE_POTION,
        /** When hit by a mob, damage every hostile mob within {@code radius} (+ optional {@code potion}). */ RETALIATE_NOVA,
        /** If the mob is below {@code hpFraction} of its max health, deal {@code magnitude} extra damage. */ EXECUTE
    }

    // ---- compact factories (keep RuneType readable) -------------------------------------------------------------

    public static RuneThreshold lifesteal(int pieces, double pct, String hint) {
        return new RuneThreshold(pieces, Trigger.MELEE_HIT, Effect.LIFESTEAL, pct, 0, 0, null, 0, 0, 0, hint);
    }

    public static RuneThreshold healOnKill(int pieces, double health, long cd, String hint) {
        return new RuneThreshold(pieces, Trigger.KILL, Effect.HEAL_SELF, health, 0, 0, null, 0, 0, cd, hint);
    }

    public static RuneThreshold bonus(int pieces, Trigger trigger, double dmg, long cd, String hint) {
        return new RuneThreshold(pieces, trigger, Effect.BONUS_DAMAGE, dmg, 0, 0, null, 0, 0, cd, hint);
    }

    public static RuneThreshold nova(int pieces, Trigger trigger, double dmg, double radius, long cd, String hint) {
        return new RuneThreshold(pieces, trigger, Effect.NOVA_DAMAGE, dmg, radius, 0, null, 0, 0, cd, hint);
    }

    public static RuneThreshold chain(int pieces, double dmg, double radius, long cd, String hint) {
        return new RuneThreshold(pieces, Trigger.ANY_HIT, Effect.CHAIN_DAMAGE, dmg, radius, 0, null, 0, 0, cd, hint);
    }

    public static RuneThreshold potionTarget(int pieces, Trigger trigger, PotionEffectType type, int dur, int amp,
                                             long cd, String hint) {
        return new RuneThreshold(pieces, trigger, Effect.POTION_TARGET, 0, 0, 0, type, dur, amp, cd, hint);
    }

    public static RuneThreshold potionSelf(int pieces, Trigger trigger, PotionEffectType type, int dur, int amp,
                                           long cd, String hint) {
        return new RuneThreshold(pieces, trigger, Effect.POTION_SELF, 0, 0, 0, type, dur, amp, cd, hint);
    }

    public static RuneThreshold passivePotion(int pieces, PotionEffectType type, int amp, String hint) {
        return new RuneThreshold(pieces, Trigger.PASSIVE, Effect.PASSIVE_POTION, 0, 0, 0, type, 0, amp, 0, hint);
    }

    public static RuneThreshold retaliate(int pieces, double dmg, double radius, PotionEffectType type, int dur,
                                          int amp, long cd, String hint) {
        return new RuneThreshold(pieces, Trigger.TAKE_MOB_DAMAGE, Effect.RETALIATE_NOVA, dmg, radius, 0, type, dur, amp, cd, hint);
    }

    public static RuneThreshold execute(int pieces, Trigger trigger, double bonus, double hpFraction, long cd, String hint) {
        return new RuneThreshold(pieces, trigger, Effect.EXECUTE, bonus, 0, hpFraction, null, 0, 0, cd, hint);
    }
}
