package com.tricore.dungeon.instance;

import com.tricore.dungeon.world.RoomPaster;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the slot grid: acquire hands out distinct free cells until full, release frees exactly
 * one, claim re-adopts a specific cell (boot reconcile), and the geometry keeps every slot inside a wide void moat
 * (pitch ≫ footprint) so instances can never overlap (roadmap P3).
 */
class SlotPoolTest {

    private SlotPool pool() {
        // Canon defaults: 8×8 grid, 1024 pitch, 512 footprint, Y 64→192 (height 128).
        return new SlotPool(8, 1024, 512, 64, 128);
    }

    @Test
    void capacityIsGridSquared() {
        assertEquals(64, pool().capacity());
    }

    @Test
    void acquireHandsOutDistinctCellsUntilFull() {
        SlotPool p = new SlotPool(2, 1024, 512, 64, 128); // 4 slots
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < 4; i++) {
            Optional<InstanceSlot> s = p.acquire();
            assertTrue(s.isPresent(), "slot " + i + " should be available");
            assertTrue(seen.add(s.get().gridX() + "," + s.get().gridZ()), "cells must be distinct");
        }
        assertTrue(p.isFull());
        assertTrue(p.acquire().isEmpty(), "a full pool hands out nothing");
        assertEquals(4, p.inUse());
    }

    @Test
    void releaseFreesExactlyOneSlot() {
        SlotPool p = pool();
        InstanceSlot s = p.acquire().orElseThrow();
        assertEquals(1, p.inUse());
        assertTrue(p.release(s));
        assertEquals(0, p.inUse());
        assertFalse(p.release(s), "releasing an already-free slot returns false");
    }

    @Test
    void claimReAdoptsASpecificCellAndBlocksDoubleClaim() {
        SlotPool p = pool();
        Optional<InstanceSlot> claimed = p.claim(3, 5);
        assertTrue(claimed.isPresent());
        assertEquals(3, claimed.get().gridX());
        assertEquals(5, claimed.get().gridZ());
        assertEquals(1, p.inUse());
        assertTrue(p.claim(3, 5).isEmpty(), "cannot claim an already-reserved cell");
        assertTrue(p.claim(99, 99).isEmpty(), "cannot claim out of range");
    }

    @Test
    void releaseAllClearsEverything() {
        SlotPool p = pool();
        p.acquire();
        p.acquire();
        p.claim(7, 7);
        assertEquals(3, p.inUse());
        p.releaseAll();
        assertEquals(0, p.inUse());
    }

    @Test
    void slotGeometrySitsInsideAWideMoat() {
        SlotPool p = pool();
        InstanceSlot a = p.slotAt(0, 0);
        InstanceSlot b = p.slotAt(0, 1);
        // Footprint 512 with 1024 pitch → a full 512-block void gap between neighbours (≥256 moat).
        int gap = b.originZ() - (a.originZ() + a.footprint());
        assertEquals(512, gap);
        assertNotEquals(a.originZ(), b.originZ());
        RoomPaster.Region r = a.region("dungeon");
        assertEquals(511, r.maxX() - r.minX()); // 512-wide inclusive
        assertEquals(127, r.maxY() - r.minY()); // 128-tall inclusive
        assertEquals(64, r.minY());
        assertEquals(512L * 512L * 128L, r.volume());
    }
}
