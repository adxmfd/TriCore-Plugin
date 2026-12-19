package com.tricore.dungeon.def;

import java.util.Optional;

/**
 * One difficulty tier's tunables ({@code canon/dungeons.md} §3 / {@code spine.md} §3.8). Difficulty adds
 * <b>elites, affixes and mechanics first</b>, HP/damage scaling second and capped — never pure bullet-sponge
 * inflation. Every field is an INITIAL PLAYTEST VALUE and a config dial; the <i>shape</i> is canon.
 *
 * <p>Consumed by: boss-HP scaling ({@code bossHP = 350 × hpMult × (1+(p-1)×0.5)}), the mob-damage ceiling, the
 * death-core shared-lives pool ({@code spine.md} §6.1), {@link com.tricore.dungeon.world.LayoutGenerator} (elite
 * count / rare-room chance / rest rooms / affix count), the loot roller ({@code rewardMult}), and RNG-meter
 * progress-per-run. Attunement to <i>enter</i> a tier is the account flag earned by completing the tier below it
 * ({@code spine.md} §1.1) — {@link #requiresCompletionOf()} names that predecessor.
 *
 * @param id            lowercase tier id ({@code normal}…{@code mythic})
 * @param order         0-based position in the fixed ladder (normal=0 … mythic=4)
 * @param hpMult        boss/enemy HP multiplier (the only per-tier HP lever)
 * @param damageMult    mob outgoing-damage multiplier (ceiling law still binds — see spine §3.8)
 * @param eliteMin      minimum elites rolled into a run
 * @param eliteMax      maximum elites rolled into a run
 * @param rareRoomChance probability a rare room rolls (0..1)
 * @param affixCount    how many affixes roll active on a run (0 at normal)
 * @param rewardMult    loot quantity/quality multiplier + RNG-meter progress step
 * @param restRooms     guaranteed rest rooms (decreases with difficulty; 0 = none)
 * @param lives         shared party life pool for the run
 * @param rewardRollsMin minimum weighted reward-chest rolls per finisher (R8 6–12 loot system; NOT RNG-meter)
 * @param rewardRollsMax maximum weighted reward-chest rolls per finisher (a per-finisher count is drawn in this range)
 */
public record DifficultyDef(
        String id,
        int order,
        double hpMult,
        double damageMult,
        int eliteMin,
        int eliteMax,
        double rareRoomChance,
        int affixCount,
        double rewardMult,
        int restRooms,
        int lives,
        int rewardRollsMin,
        int rewardRollsMax) {

    /** The predecessor tier that must be completed (per dungeon) to attune into this one; empty for {@code normal}. */
    public Optional<String> requiresCompletionOf() {
        if (order <= 0) return Optional.empty();
        return Optional.of(DifficultyRegistry.ORDER.get(order - 1));
    }

    /** True for the top tier ({@code mythic}) — nothing harder. */
    public boolean isHardest() {
        return order >= DifficultyRegistry.ORDER.size() - 1;
    }

    /** Boss HP for {@code participants} players: {@code baseSolo × hpMult × (1 + (p-1)×0.5)} (dungeons.md §3). */
    public double bossHp(double baseSolo, int participants) {
        int p = Math.max(1, participants);
        return baseSolo * hpMult * (1.0 + (p - 1) * 0.5);
    }

    /**
     * A randomized reward-roll count for one finisher, drawn uniformly in
     * {@code [rewardRollsMin, rewardRollsMax]} (R8 6–12 loot system). This is the number of weighted
     * {@link com.tricore.dungeon.reward.LootTable} rolls the reward chest stages for a finisher — it is
     * <b>independent of and never routed through</b> the RNG meter.
     */
    public int rolledRewardCount() {
        int lo = Math.max(0, rewardRollsMin);
        int hi = Math.max(lo, rewardRollsMax);
        return hi == lo ? lo : lo + (int) (Math.random() * (hi - lo + 1));
    }
}
