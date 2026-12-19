package com.tricore.dungeon.mob;

import java.util.Locale;

/**
 * A dungeon mob's authored special mechanic ({@code dungeon-combat} spec Part 2/10). Every ability is telegraphed
 * and/or strictly cooldown-gated (the cooldown lives here, in ticks) so encounters stay readable and fair — no
 * unavoidable tracking damage, no debuff-every-hit spam. Executed centrally by {@link DungeonMobAbilities} off the
 * {@link com.tricore.dungeon.DungeonManager} single ticker (no per-mob schedulers). Pure data — no Bukkit.
 *
 * <p>Design intent per ability:
 * <ul>
 *   <li>{@link #NONE} — pure stat mob (Crypt Walker, Graveguard); its threat is durability/melee.</li>
 *   <li>{@link #CURSED_ARROW} — Bone Archer occasionally looses a Slow/Weakness arrow (never every shot).</li>
 *   <li>{@link #LUNGE} — Crypt Reaver telegraphs then dashes toward its target (dodgeable — the direction is
 *       snapshotted at telegraph time, not homing).</li>
 *   <li>{@link #BLINK} — Soul Wraith repositions next to a player (always reachable — it teleports TO a member,
 *       never away into the void).</li>
 *   <li>{@link #PLAGUE_ZONE} — Plaguebearer drops a small, brief, particle-marked poison zone (area denial; no
 *       blocks, PvE only).</li>
 *   <li>{@link #MEND} — Crypt Priest heals nearby dungeon undead on a slow cast with an obvious tell (a priority
 *       kill); healing never re-triggers a cast and is capped so multiple priests cannot runaway-stack.</li>
 *   <li>{@link #BRUTE_SLAM} — Bone Brute's telegraphed heavy slam (big knockback, avoidable).</li>
 *   <li>{@link #GUARD_SLAM} — Elite Graveguard's ONE enhanced mechanic: a slam that also briefly shields itself.</li>
 *   <li>{@link #MINIBOSS_KIT} — Crypt Miniboss's small real moveset (alternating cleave / charge).</li>
 *   <li>{@link #WEB_SNARE} — Mines Webbinder / Catacombs Shrieker: a telegraphed ground zone that roots (Slowness),
 *       no damage and no blocks — control, fully dodgeable.</li>
 *   <li>{@link #SONIC_BURST} — Catacombs Resonant Caster: a telegraphed sonic ground burst (capped damage + brief
 *       Darkness + light knockback).</li>
 *   <li>{@link #GRAVITY_LIFT} — Vault Gravity Caster: a telegraphed ground well that briefly Levitates + Slows (no
 *       damage) — repositioning pressure, dodgeable.</li>
 * </ul>
 *
 * @param cooldownTicks minimum ticks between activations (0 for {@link #NONE})
 */
public enum MobAbility {
    NONE(0),
    CURSED_ARROW(120),   // ~6s between cursed shots — the archer still shoots normal arrows in between
    LUNGE(140),          // ~7s
    BLINK(110),          // ~5.5s
    PLAGUE_ZONE(170),    // ~8.5s
    MEND(130),           // ~6.5s
    BRUTE_SLAM(180),     // ~9s heavy telegraph
    GUARD_SLAM(150),     // ~7.5s
    MINIBOSS_KIT(90),    // ~4.5s (alternates two moves, so each move ~9s)
    WEB_SNARE(160),      // ~8s telegraphed root zone (no damage)
    SONIC_BURST(150),    // ~7.5s telegraphed sonic burst
    GRAVITY_LIFT(150);   // ~7.5s telegraphed levitation/slow well (no damage)

    private final int cooldownTicks;

    MobAbility(int cooldownTicks) {
        this.cooldownTicks = cooldownTicks;
    }

    public int cooldownTicks() {
        return cooldownTicks;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
