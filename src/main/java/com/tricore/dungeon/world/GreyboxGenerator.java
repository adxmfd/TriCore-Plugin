package com.tricore.dungeon.world;

import com.tricore.dungeon.def.DungeonLayout;
import com.tricore.dungeon.def.RoomType;
import com.tricore.dungeon.instance.InstanceSlot;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.util.EnumMap;
import java.util.Map;

/**
 * Procedural greybox room geometry so the instance engine is end-to-end testable <b>before any art exists</b>
 * (roadmap P3). It renders a {@link DungeonLayout} as a connected row of enclosed rooms along +X — each a floor
 * (colour-coded by {@link RoomType} so a tester can read the run at a glance), four walls, a lit ceiling, and a
 * doorway punched through the shared wall into the next room, entrance → … → boss. Real multi-branch, structure-NBT,
 * door-anchored rooms replace this later over the same {@link RoomPaster} throttle; the engine contract is unchanged.
 *
 * <p>Pure geometry + {@link BlockData} — no scheduling, no world mutation; the throttled paste is owned by
 * {@link RoomPaster#build}.
 */
public final class GreyboxGenerator {

    /** Outer room box width/depth (blocks); interior = this − 2 walls. */
    public static final int ROOM_XZ = 22;
    /** Room interior height (blocks) incl. floor + ceiling. */
    public static final int ROOM_Y = 14;
    /** Inset of the built footprint from the slot origin corner. */
    public static final int ARENA_INSET = 8;
    /** Adjacent rooms share one wall column, so the per-room stride along +X is {@code ROOM_XZ − 1}. */
    private static final int STRIDE = ROOM_XZ - 1;

    private static final BlockData WALL = Material.DEEPSLATE_BRICKS.createBlockData();
    private static final BlockData CEILING = Material.DEEPSLATE_TILES.createBlockData();
    private static final BlockData LIGHT = Material.SEA_LANTERN.createBlockData();
    private static final Map<RoomType, BlockData> FLOORS = floors();

    private GreyboxGenerator() {}

    /** Total X-extent of a run of {@code roomCount} rooms. */
    public static int footprintWidth(int roomCount) {
        return Math.max(1, roomCount) * STRIDE + 1;
    }

    /** The block region a {@code roomCount}-room run occupies within {@code slot}. */
    public static RoomPaster.Region layoutRegion(InstanceSlot slot, String world, int roomCount) {
        int ox = slot.originX() + ARENA_INSET;
        int oy = slot.originY();
        int oz = slot.originZ() + ARENA_INSET;
        int width = footprintWidth(roomCount);
        return new RoomPaster.Region(world, ox, oy, oz, ox + width - 1, oy + ROOM_Y - 1, oz + ROOM_XZ - 1);
    }

    /** World coords of the entrance-room centre (one block above the floor) — the party spawn. */
    public static double[] entranceSpawn(RoomPaster.Region region) {
        return roomCenter(region, 0);
    }

    /** World coords of room {@code index}'s centre (one block above the floor) — mob/boss spawn anchor. */
    public static double[] roomCenter(RoomPaster.Region region, int index) {
        double x = region.minX() + index * (double) STRIDE + ROOM_XZ / 2.0;
        double z = region.minZ() + ROOM_XZ / 2.0;
        return new double[]{x, region.minY() + 1, z};
    }

    /** Which room index a local/world X falls in, clamped to {@code [0, roomCount-1]}. */
    public static int roomIndexAtX(RoomPaster.Region region, double worldX, int roomCount) {
        int idx = (int) Math.floor((worldX - region.minX()) / STRIDE);
        return Math.max(0, Math.min(roomCount - 1, idx));
    }

    /**
     * The block plan for the whole run: a row of enclosed, type-coloured rooms with a doorway through each shared
     * wall. Returns {@code null} for interior cells (they stay void-air). Consumed by {@link RoomPaster#build}.
     */
    public static RoomPaster.BlockPlan layoutPlan(DungeonLayout layout) {
        RoomType[] types = layout.rooms().stream().map(DungeonLayout.Room::type).toArray(RoomType[]::new);
        int n = types.length;
        return (lx, ly, lz, dx, dy, dz) -> {
            int roomIndex = Math.min(n - 1, lx / STRIDE);
            boolean floor = ly == 0;
            boolean ceiling = ly == dy - 1;
            boolean zWall = lz == 0 || lz == dz - 1;
            boolean xEnd = lx == 0 || lx == dx - 1;
            boolean sharedWall = lx % STRIDE == 0 && lx > 0 && lx < dx - 1;

            if (floor) return FLOORS.getOrDefault(types[roomIndex], FLOORS.get(RoomType.COMBAT));
            if (ceiling) return (lx % 6 == 3 && lz % 6 == 3) ? LIGHT : CEILING;
            if (zWall) return WALL;
            if (xEnd) return WALL;
            if (sharedWall) {
                int zc = dz / 2;
                boolean doorway = Math.abs(lz - zc) <= 1 && ly >= 1 && ly <= 3; // 3 wide × 3 tall opening
                return doorway ? null : WALL;
            }
            return null; // interior air
        };
    }

    private static Map<RoomType, BlockData> floors() {
        Map<RoomType, BlockData> m = new EnumMap<>(RoomType.class);
        m.put(RoomType.ENTRANCE, Material.SMOOTH_QUARTZ.createBlockData());
        m.put(RoomType.COMBAT, Material.POLISHED_DEEPSLATE.createBlockData());
        m.put(RoomType.ELITE, Material.RED_NETHER_BRICKS.createBlockData());
        m.put(RoomType.OBJECTIVE, Material.LAPIS_BLOCK.createBlockData());
        m.put(RoomType.PUZZLE, Material.PURPUR_BLOCK.createBlockData());
        m.put(RoomType.TRAVERSAL, Material.MOSS_BLOCK.createBlockData());
        m.put(RoomType.TREASURE, Material.GOLD_BLOCK.createBlockData());
        m.put(RoomType.REST, Material.EMERALD_BLOCK.createBlockData());
        m.put(RoomType.RARE, Material.AMETHYST_BLOCK.createBlockData());
        m.put(RoomType.SECRET, Material.SCULK.createBlockData());
        m.put(RoomType.BOSS, Material.CRYING_OBSIDIAN.createBlockData());
        return m;
    }
}
