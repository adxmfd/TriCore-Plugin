package com.tricore.dungeon.world;

import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.def.DifficultyRegistry;
import com.tricore.dungeon.def.DungeonDefinition;
import com.tricore.dungeon.def.DungeonLayout;
import com.tricore.dungeon.def.RoomType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the seed-deterministic layout planner (roadmap P3 acceptance: "LayoutGenerator
 * determinism from seed"). Locks: same seed → identical run; entrance first + boss last; total room count within
 * the dungeon's plan bounds; author minimums honoured; elite count within the difficulty band.
 */
class LayoutGeneratorTest {

    private final DungeonDefinition crypt = DungeonDefinition.defaultFor("crypt");
    private final DifficultyDef normal = DifficultyRegistry.defaults().get("normal");

    @Test
    void sameSeedIsIdentical() {
        DungeonLayout a = LayoutGenerator.plan(crypt, normal, 12345L);
        DungeonLayout b = LayoutGenerator.plan(crypt, normal, 12345L);
        assertEquals(a.rooms(), b.rooms(), "same (def,difficulty,seed) must reproduce the same run");
    }

    @Test
    void alwaysEntranceFirstBossLast() {
        for (long seed = 0; seed < 40; seed++) {
            DungeonLayout l = LayoutGenerator.plan(crypt, normal, seed);
            assertSame(RoomType.ENTRANCE, l.entrance().type(), "seed " + seed);
            assertSame(RoomType.BOSS, l.boss().type(), "seed " + seed);
            assertEquals(1, l.count(RoomType.ENTRANCE), "exactly one entrance @ seed " + seed);
            assertEquals(1, l.count(RoomType.BOSS), "exactly one boss @ seed " + seed);
        }
    }

    @Test
    void totalRoomsWithinPlanBounds() {
        for (long seed = 0; seed < 40; seed++) {
            int size = LayoutGenerator.plan(crypt, normal, seed).size();
            assertTrue(size >= crypt.roomPlan().minRooms() && size <= crypt.roomPlan().maxRooms(),
                    "crypt/normal total " + size + " out of [" + crypt.roomPlan().minRooms() + ","
                            + crypt.roomPlan().maxRooms() + "] @ seed " + seed);
        }
    }

    @Test
    void authorMinimumsAndDifficultyBandsHonoured() {
        for (long seed = 0; seed < 40; seed++) {
            DungeonLayout l = LayoutGenerator.plan(crypt, normal, seed);
            assertTrue(l.count(RoomType.COMBAT) >= 5, "combat min @ seed " + seed);
            assertEquals(1, l.count(RoomType.TREASURE), "treasure fixed at 1 @ seed " + seed);
            long elites = l.count(RoomType.ELITE);
            assertTrue(elites >= normal.eliteMin() && elites <= normal.eliteMax(),
                    "elite count " + elites + " out of difficulty band @ seed " + seed);
            // normal has 0 affixes and 1 rest room per the difficulty registry
            assertTrue(l.count(RoomType.REST) <= 1, "rest rooms bounded @ seed " + seed);
        }
    }

    @Test
    void seedsProduceVariety() {
        long distinct = java.util.stream.LongStream.range(0, 20)
                .mapToObj(s -> LayoutGenerator.plan(crypt, normal, s).rooms())
                .distinct().count();
        assertTrue(distinct > 1, "different seeds should yield more than one distinct layout");
    }
}
