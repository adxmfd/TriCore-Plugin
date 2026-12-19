package com.tricore.dungeon.world;

import org.bukkit.block.BlockFace;
import org.bukkit.block.structure.StructureRotation;

/**
 * Pure Y-axis rotation math for authored rooms. Every transform here is kept <b>consistent with</b>
 * {@link org.bukkit.block.data.BlockData#rotate(StructureRotation)} and vanilla structure placement (rotation is
 * clockwise as seen from above; {@code NORTH → EAST → SOUTH → WEST}), so a room's block orientations and its block
 * <i>positions</i> rotate together and the room renders correctly at any rotation. Y is never changed.
 *
 * <p>The position transforms mirror vanilla {@code StructureTemplate}: a block rotated about the origin is
 * re-anchored into the non-negative octant, i.e. for a {@code (sx,sz)} footprint,
 * {@code CLOCKWISE_90: (x,z) → (sz-1-z, x)}, {@code CLOCKWISE_180: (x,z) → (sx-1-x, sz-1-z)},
 * {@code COUNTERCLOCKWISE_90: (x,z) → (z, sx-1-x)}. The rotated footprint swaps X/Z for the 90° cases.
 */
public final class RoomTransform {

    private RoomTransform() {}

    /** Rotated footprint width along X for an unrotated {@code (sx,sz)} room. */
    public static int rotatedSizeX(int sx, int sz, StructureRotation r) {
        return switch (r) {
            case CLOCKWISE_90, COUNTERCLOCKWISE_90 -> sz;
            default -> sx;
        };
    }

    /** Rotated footprint depth along Z for an unrotated {@code (sx,sz)} room. */
    public static int rotatedSizeZ(int sx, int sz, StructureRotation r) {
        return switch (r) {
            case CLOCKWISE_90, COUNTERCLOCKWISE_90 -> sx;
            default -> sz;
        };
    }

    /** Rotated local X of the unrotated cell {@code (x,z)} in an {@code (sx,sz)} room. */
    public static int rotateX(int x, int z, int sx, int sz, StructureRotation r) {
        return switch (r) {
            case NONE -> x;
            case CLOCKWISE_90 -> sz - 1 - z;
            case CLOCKWISE_180 -> sx - 1 - x;
            case COUNTERCLOCKWISE_90 -> z;
        };
    }

    /** Rotated local Z of the unrotated cell {@code (x,z)} in an {@code (sx,sz)} room. */
    public static int rotateZ(int x, int z, int sx, int sz, StructureRotation r) {
        return switch (r) {
            case NONE -> z;
            case CLOCKWISE_90 -> x;
            case CLOCKWISE_180 -> sz - 1 - z;
            case COUNTERCLOCKWISE_90 -> sx - 1 - x;
        };
    }

    /**
     * Rotate a horizontal {@link BlockFace} clockwise-from-above by {@code r} — matches
     * {@link org.bukkit.block.data.BlockData#rotate(StructureRotation)} so a connector's facing and the block it sits
     * in rotate identically. Non-horizontal faces are returned unchanged.
     */
    public static BlockFace rotateFace(BlockFace f, StructureRotation r) {
        int steps = switch (r) {
            case NONE -> 0;
            case CLOCKWISE_90 -> 1;
            case CLOCKWISE_180 -> 2;
            case COUNTERCLOCKWISE_90 -> 3;
        };
        BlockFace cur = f;
        for (int i = 0; i < steps; i++) {
            cur = cw(cur);
        }
        return cur;
    }

    private static BlockFace cw(BlockFace f) {
        return switch (f) {
            case NORTH -> BlockFace.EAST;
            case EAST -> BlockFace.SOUTH;
            case SOUTH -> BlockFace.WEST;
            case WEST -> BlockFace.NORTH;
            default -> f;
        };
    }
}
