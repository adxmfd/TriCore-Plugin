package com.tricore.dungeon.def;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the room-archetype geometry ({@code dungeon-combat} spec Part 7): standardized, centered,
 * rotation-symmetric 4-wide doorways (16 → 6|4|6, 20 → 8|4|8) and the per-archetype connector layout + rotation.
 */
class RoomArchetypeTest {

    @Test
    void doorwayGeometryFor16WideRoom() {
        assertEquals(4, RoomArchetype.DOORWAY_WIDTH);
        assertEquals(6, RoomArchetype.wallLength(16));       // 6 | 4 | 6
        assertEquals(6, RoomArchetype.doorwayStart(16));
        assertEquals(16, RoomArchetype.doorwayStart(16) * 2 + RoomArchetype.DOORWAY_WIDTH);
    }

    @Test
    void doorwayGeometryFor20WideRoom() {
        assertEquals(8, RoomArchetype.wallLength(20));        // 8 | 4 | 8
        assertEquals(20, RoomArchetype.doorwayStart(20) * 2 + RoomArchetype.DOORWAY_WIDTH);
    }

    @Test
    void doorwayIsSymmetricSoRotationIsCompatible() {
        for (int f : new int[]{16, 20, 24, 32}) {
            assertTrue(RoomArchetype.supportsFootprint(f), "footprint " + f);
            assertEquals(f, RoomArchetype.wallLength(f) * 2 + RoomArchetype.DOORWAY_WIDTH, "footprint " + f);
        }
    }

    @Test
    void oddOrTooSmallFootprintsAreRejected() {
        assertFalse(RoomArchetype.supportsFootprint(15)); // odd → unequal wall runs → not rotation-symmetric
        assertFalse(RoomArchetype.supportsFootprint(4));  // no room for a doorway + walls
        assertThrows(IllegalArgumentException.class, () -> RoomArchetype.wallLength(15));
        assertThrows(IllegalArgumentException.class, () -> RoomArchetype.wallLength(5));
    }

    @Test
    void connectorCountsPerArchetype() {
        assertEquals(2, RoomArchetype.STRAIGHT.connectorCount());
        assertEquals(2, RoomArchetype.CORNER.connectorCount());
        assertEquals(3, RoomArchetype.T_JUNCTION.connectorCount());
        assertEquals(2, RoomArchetype.COMBAT.connectorCount());
        assertEquals(1, RoomArchetype.DEAD_END.connectorCount());
        assertTrue(RoomArchetype.DEAD_END.isSideVault());
        assertFalse(RoomArchetype.STRAIGHT.isSideVault());
    }

    @Test
    void straightHasOppositeDoorways() {
        Set<ConnectorSide> c = RoomArchetype.STRAIGHT.connectors();
        assertTrue(c.contains(ConnectorSide.NORTH) && c.contains(ConnectorSide.SOUTH));
    }

    @Test
    void rotationRotatesTheConnectorSet() {
        Set<ConnectorSide> r = RoomArchetype.STRAIGHT.connectors(1); // 90° CW: N,S → E,W
        assertEquals(2, r.size());
        assertTrue(r.contains(ConnectorSide.EAST) && r.contains(ConnectorSide.WEST));
        assertEquals(RoomArchetype.T_JUNCTION.connectors(), RoomArchetype.T_JUNCTION.connectors(4)); // full turn
    }

    @Test
    void fromIdHandlesSideVaultAlias() {
        assertEquals(RoomArchetype.DEAD_END, RoomArchetype.fromId("side_vault"));
        assertEquals(RoomArchetype.DEAD_END, RoomArchetype.fromId("dead_end"));
        assertEquals(RoomArchetype.COMBAT, RoomArchetype.fromId("COMBAT"));
        assertNull(RoomArchetype.fromId("nope"));
        assertNull(RoomArchetype.fromId(null));
    }

    @Test
    void connectorSideOppositeAndRotate() {
        assertEquals(ConnectorSide.SOUTH, ConnectorSide.NORTH.opposite());
        assertEquals(ConnectorSide.WEST, ConnectorSide.EAST.opposite());
        assertEquals(ConnectorSide.EAST, ConnectorSide.NORTH.rotateClockwise());
        assertEquals(ConnectorSide.NORTH, ConnectorSide.NORTH.rotate(4));
        assertEquals(ConnectorSide.WEST, ConnectorSide.NORTH.rotate(-1));
    }

    @Test
    void defaultForMapsCombatRoomsToCombatArchetype() {
        assertEquals(RoomArchetype.COMBAT, RoomArchetype.defaultFor(RoomType.COMBAT));
        assertEquals(RoomArchetype.COMBAT, RoomArchetype.defaultFor(RoomType.ELITE));
        assertEquals(RoomArchetype.DEAD_END, RoomArchetype.defaultFor(RoomType.TREASURE));
        assertEquals(RoomArchetype.STRAIGHT, RoomArchetype.defaultFor(RoomType.TRAVERSAL));
    }
}
