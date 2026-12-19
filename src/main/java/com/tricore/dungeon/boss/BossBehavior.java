package com.tricore.dungeon.boss;

import org.bukkit.entity.EntityType;

/**
 * A dungeon boss's family-specific fight ({@code same-day} Phase 6). Each of the five families supplies its OWN
 * behavior with a genuinely distinct mechanic set, while {@link DungeonBoss} provides the shared controller and
 * {@link BossContext} the shared telegraphed toolbox. Selected per family in {@code DungeonMobManager.spawnBoss}.
 *
 * <p>Implementations must keep every heavy hit telegraphed + capped (via the context) and never one-shot; the
 * controller guarantees the arena leash, effective-HP scaling, one-time award, and add cleanup around them.
 */
public interface BossBehavior {

    /** The vanilla base entity for this boss (e.g. a scaled Spider for the Broodmother). */
    EntityType entityType();

    /** Run this boss's mechanics for one tick — schedule telegraphed attacks / phases via {@code ctx}. */
    void tick(BossContext ctx);

    /** Optional one-time setup when the boss spawns. */
    default void onSpawn(BossContext ctx) {}
}
