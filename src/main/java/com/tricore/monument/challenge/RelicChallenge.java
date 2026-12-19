package com.tricore.monument.challenge;

import net.kyori.adventure.text.Component;

import java.util.List;

/**
 * One relic's server-scale acquisition challenge. Each implementation lives in {@code challenge/types/} and may
 * have completely custom logic (biome discovery, boss fights, a resource offering, a co-op ritual…). The
 * {@link ChallengeManager} owns the shared concerns — persistence, prerequisite gating, awarding the physical
 * relic, announcements and progress displays — so a challenge only has to <em>track its objective</em> and call
 * {@link ChallengeManager#onObjectiveComplete(String, org.bukkit.entity.Player)} when the server finishes it.
 *
 * <p>A challenge is only {@link #enable()}d while it is actually workable (config-enabled, prerequisites met,
 * relic not yet awarded or inserted); the manager calls {@link #disable()} the moment that stops being true,
 * so listeners/tasks don't run once a relic is done. That satisfies the "stop checking when complete" rule.
 */
public interface RelicChallenge {

    /** The relic id this challenge awards (matches a {@code relics.<id>} key), e.g. {@code exploration}. */
    String relicId();

    /** A human-facing title for menus/announcements, e.g. "The Infernal Gauntlet". */
    default String displayName() {
        return relicId();
    }

    /** Start tracking: register listeners / schedule tasks. Only called while the challenge is workable. */
    void enable();

    /** Stop tracking: unregister listeners / cancel tasks. Safe to call when already disabled. */
    void disable();

    /** @return true once the server-wide objective has been met (read from persisted progress). */
    boolean isObjectiveComplete();

    /** Admin/debug: force the objective complete (the manager then awards the relic). */
    void forceComplete();

    /** Admin/debug: wipe this challenge's persisted progress. */
    void reset();

    /**
     * Whether this challenge must keep running <em>after</em> its relic is awarded/inserted (instead of the usual
     * disable-on-award). Used by challenges with ongoing post-completion upkeep — e.g. Nature must keep its
     * gathered Sanctuary animals contained forever. The manager still {@link #disable()}s it on module stop and
     * on reset. Default: false (disable as soon as the relic is done).
     */
    default boolean runsAfterAward() {
        return false;
    }

    /**
     * Called when this relic's summoned boss despawns because every player who fought it has died (a failed
     * attempt — see {@link com.tricore.monument.boss.MonumentBoss}). The challenge should re-open the path to a
     * fresh summon item (its summon item was already consumed when the boss spawned). Default: no-op.
     */
    default void onBossFailed() {
    }

    /** Coarse numerator for the generic progress bar (e.g. biomes discovered). */
    int progressCurrent();

    /** Coarse denominator for the generic progress bar (e.g. biomes required). */
    int progressTarget();

    /**
     * Detailed status lines for {@code /monument relic <id>}. {@code reveal} controls whether hidden sub-goals
     * (e.g. undiscovered biome names) are shown; the manager passes the config/admin-driven value.
     */
    List<Component> statusLines(boolean reveal);
}
