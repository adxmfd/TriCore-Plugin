package com.tricore.dungeon.world;

import com.tricore.dungeon.def.DungeonLayout;
import com.tricore.dungeon.def.RoomTemplate;
import com.tricore.dungeon.def.RoomType;
import org.bukkit.NamespacedKey;
import org.bukkit.block.BlockFace;
import org.bukkit.block.structure.StructureRotation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the branching {@link RoomRouteGenerator} ({@code same-day} Phase 1/15). Exercises the
 * Bukkit-free {@code generate(..., Function, ...)} core with hand-built templates that mirror the authored catalog
 * geometry (4-wide centred doorways), so the graph router is verified headless: determinism, full placement,
 * overlap-freedom, boss reachability, connectivity (every room mates an entry), and that multi-connector rooms
 * actually produce branches (not a single chain).
 */
class RoomRouteGeneratorTest {

    private static RoomTemplate.ConnectorSpec con(int x, int y, int z, BlockFace f) {
        return new RoomTemplate.ConnectorSpec(x, y, z, f, "door", "");
    }

    private static RoomTemplate tmpl(String id, RoomType type, int sx, int sy, int sz,
                                     List<RoomTemplate.ConnectorSpec> connectors) {
        return new RoomTemplate(id, "shared", type, NamespacedKey.minecraft(id), sx, sy, sz,
                connectors, List.of(), 1.0, EnumSet.allOf(StructureRotation.class), Set.of());
    }

    /** A template provider mirroring the authored catalog's geometry + type coverage. */
    private static Function<RoomType, List<RoomTemplate>> provider() {
        RoomTemplate straight = tmpl("straight", RoomType.ENTRANCE, 16, 14, 16,
                List.of(con(7, 1, 0, BlockFace.NORTH), con(7, 1, 15, BlockFace.SOUTH)));
        RoomTemplate straightT = tmpl("straight_t", RoomType.TRAVERSAL, 16, 14, 16,
                List.of(con(7, 1, 0, BlockFace.NORTH), con(7, 1, 15, BlockFace.SOUTH)));
        RoomTemplate combat = tmpl("combat", RoomType.COMBAT, 20, 15, 20,
                List.of(con(9, 1, 0, BlockFace.NORTH), con(9, 1, 19, BlockFace.SOUTH)));
        RoomTemplate tjunction = tmpl("tjunction", RoomType.COMBAT, 16, 14, 16,
                List.of(con(0, 1, 7, BlockFace.WEST), con(15, 1, 7, BlockFace.EAST), con(7, 1, 15, BlockFace.SOUTH)));
        RoomTemplate tjunctionO = tmpl("tjunction_o", RoomType.OBJECTIVE, 16, 14, 16,
                List.of(con(0, 1, 7, BlockFace.WEST), con(15, 1, 7, BlockFace.EAST), con(7, 1, 15, BlockFace.SOUTH)));
        RoomTemplate corner = tmpl("corner", RoomType.TRAVERSAL, 16, 14, 16,
                List.of(con(15, 1, 7, BlockFace.EAST), con(7, 1, 15, BlockFace.SOUTH)));
        RoomTemplate deadend = tmpl("deadend", RoomType.TREASURE, 16, 14, 16,
                List.of(con(7, 1, 15, BlockFace.SOUTH)));
        RoomTemplate boss = tmpl("boss", RoomType.BOSS, 22, 12, 22,
                List.of(con(10, 1, 21, BlockFace.SOUTH)));

        Map<RoomType, List<RoomTemplate>> map = new EnumMap<>(RoomType.class);
        map.put(RoomType.ENTRANCE, List.of(straight));
        map.put(RoomType.COMBAT, List.of(combat, tjunction));
        map.put(RoomType.TRAVERSAL, List.of(corner, straightT));
        map.put(RoomType.OBJECTIVE, List.of(tjunctionO));
        map.put(RoomType.TREASURE, List.of(deadend));
        map.put(RoomType.BOSS, List.of(boss));
        return t -> map.getOrDefault(t, List.of());
    }

    private static DungeonLayout layout(long seed) {
        List<DungeonLayout.Room> rooms = new ArrayList<>();
        RoomType[] mid = {RoomType.COMBAT, RoomType.COMBAT, RoomType.TRAVERSAL, RoomType.OBJECTIVE,
                RoomType.COMBAT, RoomType.TREASURE};
        rooms.add(new DungeonLayout.Room(0, RoomType.ENTRANCE));
        for (int i = 0; i < mid.length; i++) rooms.add(new DungeonLayout.Room(i + 1, mid[i]));
        rooms.add(new DungeonLayout.Room(rooms.size(), RoomType.BOSS));
        return new DungeonLayout(rooms, seed);
    }

    private static RoomRouteGenerator.Result route(long seed) {
        return RoomRouteGenerator.generate(layout(seed), provider(), "crypt", 0, 64, 0, 512, 128, "test");
    }

    @Test
    void routesSuccessfullyAndPlacesEveryRoom() {
        RoomRouteGenerator.Result r = route(1234L);
        assertTrue(r.ok(), "route should succeed: " + r.failure());
        assertEquals(8, r.rooms().size(), "all rooms placed");
    }

    @Test
    void isDeterministicBySeed() {
        RoomRouteGenerator.Result a = route(999L);
        RoomRouteGenerator.Result b = route(999L);
        assertTrue(a.ok() && b.ok());
        assertEquals(a.rooms().size(), b.rooms().size());
        for (int i = 0; i < a.rooms().size(); i++) {
            assertEquals(a.rooms().get(i).aabb().minX(), b.rooms().get(i).aabb().minX(), "room " + i + " X");
            assertEquals(a.rooms().get(i).aabb().minZ(), b.rooms().get(i).aabb().minZ(), "room " + i + " Z");
        }
    }

    @Test
    void placedRoomsNeverOverlap() {
        RoomRouteGenerator.Result r = route(42L);
        assertTrue(r.ok());
        List<PlacedRoom> rooms = r.rooms();
        for (int i = 0; i < rooms.size(); i++) {
            for (int j = i + 1; j < rooms.size(); j++) {
                assertFalse(intersect(rooms.get(i).aabb(), rooms.get(j).aabb()),
                        "rooms " + i + " and " + j + " overlap");
            }
        }
    }

    @Test
    void bossRoomIsPlacedAndReachable() {
        RoomRouteGenerator.Result r = route(7L);
        assertTrue(r.ok());
        PlacedRoom boss = r.rooms().stream()
                .filter(pr -> pr.template().type() == RoomType.BOSS).findFirst().orElse(null);
        assertTrue(boss != null, "boss room placed");
        // Reachable: the boss's single connector is consumed (mated to its parent in the tree).
        long used = boss.connectors().stream().filter(PlacedRoom.PlacedConnector::used).count();
        assertEquals(1, used, "boss entry connector mated to the tree");
    }

    @Test
    void bossIsPlacedDeep_notOneDoorwayFromTheEntrance() {
        // Regression: the branching router must keep the boss at a deep leaf. boss.depth() == 1 would mean it mated the
        // entrance directly (player walks in → skips the dungeon). Depth-first boss attachment must prevent that.
        for (long seed = 0; seed < 25; seed++) {
            RoomRouteGenerator.Result r = route(seed);
            if (!r.ok()) continue;
            PlacedRoom boss = r.rooms().stream()
                    .filter(pr -> pr.template().type() == RoomType.BOSS).findFirst().orElseThrow();
            assertTrue(boss.depth() >= 2,
                    "boss must be deep (parent != entrance); depth was " + boss.depth() + " at seed " + seed);
        }
    }

    @Test
    void everyNonEntranceRoomMatesAnEntry() {
        RoomRouteGenerator.Result r = route(555L);
        assertTrue(r.ok());
        for (PlacedRoom pr : r.rooms()) {
            if (pr.roomIndex() == 0) continue; // the entrance is the root — no incoming connector
            long used = pr.connectors().stream().filter(PlacedRoom.PlacedConnector::used).count();
            assertTrue(used >= 1, "room " + pr.roomIndex() + " must mate an entry connector (connected tree)");
        }
    }

    @Test
    void multiConnectorRoomsProduceBranches_notASingleChain() {
        // Across seeds, the branching router must at least sometimes produce a real branch node: the entrance (root)
        // with 2 children, or an interior room with 2 children (entry + 2 exits used). A pure chain never would.
        boolean sawBranch = false;
        for (long seed = 0; seed < 25 && !sawBranch; seed++) {
            RoomRouteGenerator.Result r = route(seed);
            if (!r.ok()) continue;
            for (PlacedRoom pr : r.rooms()) {
                long used = pr.connectors().stream().filter(PlacedRoom.PlacedConnector::used).count();
                boolean root = pr.roomIndex() == 0;
                if ((root && used >= 2) || (!root && used >= 3)) {
                    sawBranch = true;
                    break;
                }
            }
        }
        assertTrue(sawBranch, "the router must be able to branch (a node with 2+ children), not only chain");
    }

    private static boolean intersect(RoomPaster.Region a, RoomPaster.Region b) {
        return a.minX() <= b.maxX() && b.minX() <= a.maxX()
                && a.minY() <= b.maxY() && b.minY() <= a.maxY()
                && a.minZ() <= b.maxZ() && b.minZ() <= a.maxZ();
    }
}
