package com.tricore.dungeon.instance;

import com.tricore.dungeon.world.RoomPaster;

/**
 * A reserved footprint in the void dungeon world — one cell of the {@link SlotPool} grid. Slots are laid out on a
 * fixed pitch (default 1024) far larger than the footprint (default 512) so every instance is separated by a wide
 * void moat (≥256) and can never see or interact with a neighbour ({@code dungeons-design.md} §4 / roadmap P3).
 *
 * <p>A slot is a pure value: it carries its grid coordinates and its computed block origin/size, and can hand back
 * the {@link RoomPaster.Region} that bounds it (used for the CLEANING air-fill and the geofence AABB). It holds no
 * live state — occupancy is owned by the {@link SlotPool}.
 */
public record InstanceSlot(int gridX, int gridZ, int originX, int originY, int originZ, int footprint, int height) {

    /** The block region this slot spans, in {@code world} — the paste/cleanup/geofence bounds. */
    public RoomPaster.Region region(String world) {
        return new RoomPaster.Region(world, originX, originY, originZ,
                originX + footprint - 1, originY + height - 1, originZ + footprint - 1);
    }

    /** Block X of the slot's horizontal centre. */
    public int centerX() {
        return originX + footprint / 2;
    }

    /** Block Z of the slot's horizontal centre. */
    public int centerZ() {
        return originZ + footprint / 2;
    }

    /** A stable flat index for this cell given the grid width (used for reconcile bookkeeping / logging). */
    public int index(int gridWidth) {
        return gridX * gridWidth + gridZ;
    }
}
