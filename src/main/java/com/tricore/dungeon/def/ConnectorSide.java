package com.tricore.dungeon.def;

/**
 * A cardinal edge of a square room where a doorway/connector can sit ({@code dungeon-combat} spec Part 7). Kept
 * rotation-aware ({@link #rotateClockwise}) so an authored {@link RoomArchetype} can be placed at any of the four
 * rotations and its connectors rotate with it. Pure data — no Bukkit.
 */
public enum ConnectorSide {
    NORTH, EAST, SOUTH, WEST;

    /** The opposite edge (NORTH↔SOUTH, EAST↔WEST). */
    public ConnectorSide opposite() {
        return switch (this) {
            case NORTH -> SOUTH;
            case SOUTH -> NORTH;
            case EAST -> WEST;
            case WEST -> EAST;
        };
    }

    /** This edge after a 90° clockwise room rotation (NORTH→EAST→SOUTH→WEST→NORTH). */
    public ConnectorSide rotateClockwise() {
        return switch (this) {
            case NORTH -> EAST;
            case EAST -> SOUTH;
            case SOUTH -> WEST;
            case WEST -> NORTH;
        };
    }

    /** This edge after {@code quarterTurns} 90° clockwise rotations (any integer; normalised). */
    public ConnectorSide rotate(int quarterTurns) {
        ConnectorSide s = this;
        int turns = ((quarterTurns % 4) + 4) % 4;
        for (int i = 0; i < turns; i++) s = s.rotateClockwise();
        return s;
    }
}
