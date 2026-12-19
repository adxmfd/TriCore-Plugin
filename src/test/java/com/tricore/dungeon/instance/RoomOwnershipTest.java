package com.tricore.dungeon.instance;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure regression for per-room mob ownership + local room-clear ({@code dungeon-combat} hotfix Parts 2/6/7). A dungeon
 * mob belongs to exactly one room; a mob in another room can never change its room id; and a room's clear condition is
 * governed ONLY by that room's tracked set. {@link DungeonInstance} tracking is pure state (no Bukkit), so a bare
 * instance (null difficulty/slot) exercises it directly.
 */
class RoomOwnershipTest {

    private static DungeonInstance instance() {
        return new DungeonInstance(UUID.randomUUID(), "crypt", null, null, "dungeon", 0L);
    }

    @Test
    void aMobBelongsToExactlyItsSpawnRoomAndDeathRemovesItFromThatRoomOnly() {
        DungeonInstance inst = instance();
        UUID a = UUID.randomUUID();
        inst.addRoomMob(3, a);
        assertTrue(inst.roomMobs(3).contains(a));
        assertEquals(3, inst.removeRoomMob(a), "removeRoomMob returns the mob's owning room");
        assertFalse(inst.roomMobs(3).contains(a));
        assertEquals(-1, inst.removeRoomMob(a), "removing an untracked mob returns -1");
    }

    @Test
    void anAdjacentRoomsMobsNeverAffectAnothersOwnershipOrClear() {
        DungeonInstance inst = instance();
        UUID room3Mob = UUID.randomUUID();
        UUID room4Mob = UUID.randomUUID();
        inst.addRoomMob(3, room3Mob);
        inst.addRoomMob(4, room4Mob);
        assertEquals(java.util.Set.of(3, 4), inst.roomsWithMobs());

        // Kill room 3's only mob → room 3's set is empty (clearable) while room 4 still has a living mob.
        assertEquals(3, inst.removeRoomMob(room3Mob));
        assertTrue(inst.roomMobs(3).isEmpty(), "room 3 clear condition met by its OWN set");
        assertFalse(inst.roomMobs(4).isEmpty(), "a living room-4 mob must NOT block room 3 from clearing");
    }

    @Test
    void roomClearIsMarkedIndependentlyPerRoom() {
        DungeonInstance inst = instance();
        assertFalse(inst.isRoomCleared(3));
        inst.markRoomCleared(3);
        assertTrue(inst.isRoomCleared(3));
        assertFalse(inst.isRoomCleared(4), "clearing room 3 must not clear room 4");
    }

    @Test
    void aLeashedMobTeleportedHomeStaysTracked() {
        // The geofence teleports a stray mob back to its room; it never calls removeRoomMob, so it stays tracked.
        DungeonInstance inst = instance();
        UUID m = UUID.randomUUID();
        inst.addRoomMob(5, m);
        // (simulate: geofence would teleport it — tracking is untouched)
        assertTrue(inst.roomMobs(5).contains(m), "a returned mob remains part of its room set");
        assertEquals(5, inst.removeRoomMob(m), "and is still removed from room 5 on death");
    }
}
