package com.tricore.dungeon.instance;

import java.util.Optional;

/**
 * Owns the fixed grid of {@link InstanceSlot}s in the void dungeon world and hands them out / takes them back
 * ({@code dungeons-design.md} §4 / roadmap P3). A {@code gridWidth × gridWidth} lattice on a {@code spacing}-block
 * pitch, each slot a {@code footprint}-block square rising {@code height} blocks from {@code baseY}. The pitch is
 * deliberately much larger than the footprint so every instance sits inside a wide void moat.
 *
 * <p>Occupancy is the single source of truth for which cells are in use; the central {@link com.tricore.dungeon
 * .DungeonManager} enforces any {@code max-concurrent} cap on top. All mutators are synchronized so acquire/release
 * is safe even though the engine ticks on the main thread (the extra guard is cheap and future-proofs off-thread
 * reconcile bookkeeping). Pure logic — no Bukkit — so it is fully unit-testable.
 */
public final class SlotPool {

    private final int gridWidth;
    private final int spacing;
    private final int footprint;
    private final int baseY;
    private final int height;
    private final boolean[] occupied;

    public SlotPool(int gridWidth, int spacing, int footprint, int baseY, int height) {
        this.gridWidth = Math.max(1, gridWidth);
        this.spacing = Math.max(1, spacing);
        this.footprint = Math.max(1, footprint);
        this.baseY = baseY;
        this.height = Math.max(1, height);
        this.occupied = new boolean[this.gridWidth * this.gridWidth];
    }

    /** Total number of spatial slots ({@code gridWidth²}). */
    public int capacity() {
        return occupied.length;
    }

    /** How many slots are currently reserved. */
    public synchronized int inUse() {
        int n = 0;
        for (boolean b : occupied) if (b) n++;
        return n;
    }

    /** True if every slot is reserved. */
    public synchronized boolean isFull() {
        return inUse() >= occupied.length;
    }

    /** Reserve the first free slot, or empty if the pool is full. */
    public synchronized Optional<InstanceSlot> acquire() {
        for (int i = 0; i < occupied.length; i++) {
            if (!occupied[i]) {
                occupied[i] = true;
                return Optional.of(slotAt(i / gridWidth, i % gridWidth));
            }
        }
        return Optional.empty();
    }

    /**
     * Reserve one specific cell (used on boot {@code reconcile()} to re-adopt a persisted instance's slot). Returns
     * the slot if the cell was free and in range; empty if it is out of range or already reserved.
     */
    public synchronized Optional<InstanceSlot> claim(int gridX, int gridZ) {
        if (gridX < 0 || gridZ < 0 || gridX >= gridWidth || gridZ >= gridWidth) return Optional.empty();
        int i = gridX * gridWidth + gridZ;
        if (occupied[i]) return Optional.empty();
        occupied[i] = true;
        return Optional.of(slotAt(gridX, gridZ));
    }

    /** Free a slot. Returns true if it was in range and had been reserved. */
    public synchronized boolean release(InstanceSlot slot) {
        if (slot == null) return false;
        int gx = slot.gridX(), gz = slot.gridZ();
        if (gx < 0 || gz < 0 || gx >= gridWidth || gz >= gridWidth) return false;
        int i = gx * gridWidth + gz;
        boolean was = occupied[i];
        occupied[i] = false;
        return was;
    }

    /** Free every slot (module disable / full reconcile reset). */
    public synchronized void releaseAll() {
        java.util.Arrays.fill(occupied, false);
    }

    /** Build the immutable slot descriptor for a grid cell (geometry only — no occupancy side effect). */
    public InstanceSlot slotAt(int gridX, int gridZ) {
        return new InstanceSlot(gridX, gridZ, gridX * spacing, baseY, gridZ * spacing, footprint, height);
    }

    public int gridWidth() {
        return gridWidth;
    }

    public int spacing() {
        return spacing;
    }

    public int footprint() {
        return footprint;
    }
}
