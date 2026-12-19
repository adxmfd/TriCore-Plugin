package com.tricore.dungeon.mob;

import com.tricore.dungeon.world.RoomPaster;

import java.util.HashSet;
import java.util.Set;

/**
 * Pure, Bukkit-free room-bounds math for the dungeon room-mob geofence (dungeon-combat hotfix Parts 1/3/5/7/8).
 * Centralises the AABB tolerance/overflow/clamp arithmetic (the manager + abilities delegate their Location-based
 * checks here) plus the graph-vs-linear room-activation decision, so all of it is unit-testable without a live server.
 *
 * <p>Region bounds are inclusive block coordinates; a block at {@code maxX} occupies up to {@code maxX + 1} in world
 * space, so the "inside" tests use {@code maxX + 1} (plus tolerance) as the far edge.
 */
public final class RoomFence {

    private RoomFence() {}

    /** True if {@code (x,y,z)} is within {@code r}'s block AABB expanded by {@code tol} horizontally (and a little in Y). */
    public static boolean inside(RoomPaster.Region r, double x, double y, double z, double tol) {
        if (r == null) return false;
        return x >= r.minX() - tol && x <= r.maxX() + 1 + tol
                && y >= r.minY() - 1 && y <= r.maxY() + 2
                && z >= r.minZ() - tol && z <= r.maxZ() + 1 + tol;
    }

    /** Max horizontal (x/z) distance {@code (x,z)} lies outside {@code r}'s AABB expanded by {@code tol}; 0 if inside. */
    public static double horizontalOverflow(RoomPaster.Region r, double x, double z, double tol) {
        if (r == null) return 0;
        double dx = Math.max(0, Math.max(r.minX() - tol - x, x - (r.maxX() + 1 + tol)));
        double dz = Math.max(0, Math.max(r.minZ() - tol - z, z - (r.maxZ() + 1 + tol)));
        return Math.max(dx, dz);
    }

    /**
     * <b>Strict, non-overlapping</b> room ownership (no horizontal tolerance, far edge EXCLUSIVE): {@code (x,y,z)} is in
     * {@code r} iff {@code minX <= x < maxX+1} (and same for Z). Because authored rooms mate flush ({@code B.minX ==
     * A.maxX+1}), an inclusive far edge would put a doorway point in BOTH rooms — this exclusive form assigns the shared
     * plane to exactly one room (the inner/higher-index one), matching {@link com.tricore.dungeon.instance.DungeonInstance#roomIndexAt}.
     * Used for TARGET ownership (a mob only pursues a member strictly inside its own room — no cross-doorway aggro).
     */
    public static boolean insideStrict(RoomPaster.Region r, double x, double y, double z) {
        if (r == null) return false;
        return x >= r.minX() && x < r.maxX() + 1
                && y >= r.minY() - 1 && y <= r.maxY() + 2
                && z >= r.minZ() && z < r.maxZ() + 1;
    }

    /**
     * Which run-rooms to activate (spawn) this tick. AUTHORED graph runs are NODE-BASED: only the entrance (index 0)
     * plus rooms a party member is CURRENTLY inside — an unentered sibling branch or the boss node stays dormant, and a
     * numerically-lower index is NOT auto-spawned just because a higher one was reached (the branching-graph fix).
     * GREYBOX runs keep the legacy linear frontier (every index {@code 0..front}), since that chain IS the walk order.
     */
    public static Set<Integer> roomsToActivate(boolean authored, int roomCount, Set<Integer> occupied, int front) {
        Set<Integer> out = new HashSet<>();
        if (authored) {
            if (roomCount > 0) out.add(0); // the entrance activates on run start
            if (occupied != null) {
                for (int r : occupied) if (r >= 0 && r < roomCount) out.add(r);
            }
        } else {
            for (int i = 0; i <= front && i < roomCount; i++) out.add(i);
        }
        return out;
    }
}
