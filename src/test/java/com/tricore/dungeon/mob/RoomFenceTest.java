package com.tricore.dungeon.mob;

import com.tricore.dungeon.world.RoomPaster;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure regression for the dungeon room-mob geofence + node-based activation ({@code dungeon-combat} hotfix). Exercises
 * {@link RoomFence} directly (Bukkit-free): the graph-vs-linear room-activation decision (Parts 1/7/8) and the AABB
 * tolerance / overflow / clamp arithmetic that keeps a mob inside its own room (Parts 3/5).
 */
class RoomFenceTest {

    /** A 16×(64→80)×16 room whose floor is at y=64 (block coords 0..15 in X/Z → world edge at 16). */
    private static final RoomPaster.Region ROOM = new RoomPaster.Region("dungeon", 0, 64, 0, 15, 80, 15);

    // ---------------------------------------------------------------- graph activation (Parts 1/7/8)

    @Test
    void authoredEnteringADeepNodeDoesNotSpawnLowerNodes() {
        // Node 6 entered in an 8-room graph must activate ONLY {entrance, 6} — never 3/4/5 (siblings/branches) or 7 (boss).
        Set<Integer> active = RoomFence.roomsToActivate(true, 8, Set.of(6), 6);
        assertEquals(Set.of(0, 6), active);
        for (int sibling : new int[]{1, 2, 3, 4, 5}) assertFalse(active.contains(sibling), "node " + sibling + " must stay dormant");
        assertFalse(active.contains(7), "boss node must not activate before it is entered");
    }

    @Test
    void authoredSiblingBranchStaysDormant() {
        // Entering the left branch (3) must not wake the right branch (5).
        assertEquals(Set.of(0, 3), RoomFence.roomsToActivate(true, 8, Set.of(3), 3));
    }

    @Test
    void authoredPartySplitActivatesOnlyTheEnteredBranches() {
        // Party split across two branches (3 and 5) → both active, but the unentered dead-end (4) stays dormant.
        assertEquals(Set.of(0, 3, 5), RoomFence.roomsToActivate(true, 8, Set.of(3, 5), 5));
    }

    @Test
    void authoredEntranceIsAlwaysActiveAndBossOnlyWhenEntered() {
        assertEquals(Set.of(0), RoomFence.roomsToActivate(true, 8, Set.of(), 0));
        assertTrue(RoomFence.roomsToActivate(true, 8, Set.of(7), 7).contains(7), "boss node activates once entered");
        assertFalse(RoomFence.roomsToActivate(true, 8, Set.of(6), 6).contains(7));
    }

    @Test
    void greyboxKeepsTheLinearFrontier() {
        assertEquals(Set.of(0, 1, 2, 3, 4, 5, 6), RoomFence.roomsToActivate(false, 8, Set.of(), 6));
    }

    @Test
    void outOfRangeOccupiedIndicesAreIgnored() {
        assertEquals(Set.of(0), RoomFence.roomsToActivate(true, 8, Set.of(-1, 99), 0));
    }

    // ---------------------------------------------------------------- geofence geometry (Parts 3/5)

    @Test
    void aMobInTheRoomCentreIsInsideWithNoOverflow() {
        assertTrue(RoomFence.inside(ROOM, 8, 65, 8, 1.0));
        assertEquals(0.0, RoomFence.horizontalOverflow(ROOM, 8, 8, 1.0));
    }

    @Test
    void aMobJustPastTheDoorwayIsToleratedNotYanked() {
        // 0.8 blocks past the far X edge (world 16) with 1-block tolerance → still "inside", overflow 0 (approach doorway).
        assertTrue(RoomFence.inside(ROOM, 16.8, 65, 8, 1.0));
        assertEquals(0.0, RoomFence.horizontalOverflow(ROOM, 16.8, 8, 1.0));
    }

    @Test
    void aMobWellOutsideOverflowsBeyondTheHardReturnDistance() {
        assertFalse(RoomFence.inside(ROOM, 25, 65, 8, 1.0));
        double overflow = RoomFence.horizontalOverflow(ROOM, 25, 8, 1.0);
        assertTrue(overflow > 3.0, "a mob 9 blocks out must exceed the hard-return distance (got " + overflow + ")");
    }

    @Test
    void strictOwnershipHasNoOverlapAtAFlushSharedEdge() {
        // Two flush-mated rooms: A = x[0..15] (far edge world 16), B = x[16..31]. The shared doorway plane x=16 must
        // belong to EXACTLY ONE room (B, the inner/higher one) — never both — so a doorway mob/player isn't double-owned.
        RoomPaster.Region a = new RoomPaster.Region("dungeon", 0, 64, 0, 15, 80, 15);
        RoomPaster.Region b = new RoomPaster.Region("dungeon", 16, 64, 0, 31, 80, 15);
        // x=16 (the shared plane) is in B only.
        assertFalse(RoomFence.insideStrict(a, 16, 65, 8), "shared plane must NOT belong to the lower room A");
        assertTrue(RoomFence.insideStrict(b, 16, 65, 8), "shared plane belongs to the inner room B");
        // x=15.9 is in A only; x=16.1 is in B only — clean, non-overlapping ownership.
        assertTrue(RoomFence.insideStrict(a, 15.9, 65, 8));
        assertFalse(RoomFence.insideStrict(b, 15.9, 65, 8));
        assertFalse(RoomFence.insideStrict(a, 16.1, 65, 8));
        assertTrue(RoomFence.insideStrict(b, 16.1, 65, 8));
    }

    @Test
    void strictOwnershipHasNoHorizontalTolerance() {
        // Unlike the geofence position band, targeting ownership is strict: a player 0.8 past the far edge is NOT owned.
        assertFalse(RoomFence.insideStrict(ROOM, 16.8, 65, 8), "strict ownership has no doorway tolerance");
        assertTrue(RoomFence.insideStrict(ROOM, 8, 65, 8));
    }
}
