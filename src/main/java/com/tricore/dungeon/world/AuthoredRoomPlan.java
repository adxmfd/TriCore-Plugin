package com.tricore.dungeon.world;

import com.tricore.dungeon.def.RoomTemplate;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.structure.Palette;
import org.bukkit.structure.Structure;

import java.util.List;
import java.util.Locale;

/**
 * A composite {@link RoomPaster.BlockPlan} over a routed set of {@link PlacedRoom}s — the authored-room equivalent of
 * {@link GreyboxGenerator#layoutPlan}. Each room's registered {@code org.bukkit.structure.Structure} palette is
 * snapshotted once (at create time, on the main thread) into a rotated {@link BlockData}{@code [x][y][z]} grid:
 * coordinates and block orientations are rotated together via {@link RoomTransform} (consistent with
 * {@link BlockData#rotate(StructureRotation)}), and every {@code structure_block}/{@code jigsaw} marker,
 * {@code structure_void} and air cell is dropped so it is left <b>untouched</b> (the void world keeps its air and no
 * marker block ever appears in play). {@link #blockAt} then maps a union-region cell to the covering room's snapshot.
 *
 * <p>Fed to the same {@link RoomPaster#build} throttle + {@code PasteHandle} cancel + {@code onArenaBuilt} flow as the
 * greybox path — the engine contract is unchanged.
 */
public final class AuthoredRoomPlan implements RoomPaster.BlockPlan {

    /** Horizontal neighbour offsets used to detect void-facing openings. */
    private static final int[][] HORIZ = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** Neighbourhood sampled to pick a blending seal block (below + horizontals). */
    private static final int[][] SAMPLE = {
            {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1},
            {2, 0, 0}, {-2, 0, 0}, {0, 0, 2}, {0, 0, -2}, {0, 1, 0}};
    private static final BlockData DEFAULT_SEAL = Bukkit.createBlockData(Material.DEEPSLATE_BRICKS);

    private final RoomPaster.Region region;
    private final Snap[] snaps;

    public AuthoredRoomPlan(RoomPaster.Region region, List<PlacedRoom> rooms) {
        this.region = region;
        this.snaps = new Snap[rooms.size()];
        for (int i = 0; i < rooms.size(); i++) {
            this.snaps[i] = snapshot(rooms.get(i));
        }
    }

    @Override
    public BlockData blockAt(int lx, int ly, int lz, int dx, int dy, int dz) {
        int wx = region.minX() + lx;
        int wy = region.minY() + ly;
        int wz = region.minZ() + lz;
        Snap owner = null;
        for (Snap s : snaps) {
            if (s.contains(wx, wy, wz)) {
                // At most one room can contain a cell (routes are overlap-free) → short-circuit is safe.
                BlockData d = s.blocks[wx - s.minX][wy - s.minY][wz - s.minZ];
                if (d != null) return d;    // a solid authored block
                owner = s;                  // an AIR/void cell inside this room — candidate for sealing
                break;
            }
        }
        if (owner == null) return null;     // between rooms → leave the void air
        // SEAL void-facing openings (unused doorways / colonnade gaps / crossroads exits that mate nothing): if a
        // horizontal neighbour steps OUTSIDE this room into the void (no other room covers it), wall this cell so
        // players/mobs can't walk or fall out into the void. A neighbour that lands in ANOTHER room is a real mated
        // passage → leave it open. Floors are solid in the NBTs, so this only ever fills door/gap AIR at the perimeter.
        if (wy <= owner.minY) return null;
        for (int[] o : HORIZ) {
            int nx = wx + o[0];
            int nz = wz + o[1];
            if (owner.contains(nx, wy, nz)) continue;   // still inside this room
            if (coveredByAnyRoom(nx, wy, nz)) continue; // steps into a neighbour room → real passage, keep open
            return sealBlock(owner, wx, wy, wz);        // steps into the void → seal
        }
        return null; // interior air, or a genuine inter-room passage → leave air
    }

    private boolean coveredByAnyRoom(int wx, int wy, int wz) {
        for (Snap s : snaps) {
            if (s.contains(wx, wy, wz)) return true;
        }
        return false;
    }

    /** Pick a solid, occluding block from {@code owner} near the opening to blend the seal patch, else deepslate bricks. */
    private static BlockData sealBlock(Snap owner, int wx, int wy, int wz) {
        for (int[] o : SAMPLE) {
            int sx = wx + o[0];
            int sy = wy + o[1];
            int sz = wz + o[2];
            if (!owner.contains(sx, sy, sz)) continue;
            BlockData d = owner.blocks[sx - owner.minX][sy - owner.minY][sz - owner.minZ];
            if (d != null && d.getMaterial().isOccluding()
                    && !d.getMaterial().name().toLowerCase(Locale.ROOT).contains("lantern")) {
                return d.clone();
            }
        }
        return DEFAULT_SEAL.clone();
    }

    private static Snap snapshot(PlacedRoom pr) {
        RoomTemplate t = pr.template();
        StructureRotation r = pr.rotation();
        int sx = t.sizeX();
        int sy = t.sizeY();
        int sz = t.sizeZ();
        int rsx = pr.sizeX();
        int rsy = pr.sizeY();
        int rsz = pr.sizeZ();
        BlockData[][][] blocks = new BlockData[rsx][rsy][rsz];
        Structure st = Bukkit.getStructureManager().getStructure(t.structureKey());
        if (st != null) {
            List<Palette> palettes = st.getPalettes();
            if (!palettes.isEmpty()) {
                for (BlockState bs : palettes.get(0).getBlocks()) {
                    Material m = bs.getType();
                    if (m == Material.STRUCTURE_VOID || m == Material.AIR) continue;      // leave untouched
                    if (m == Material.STRUCTURE_BLOCK || m == Material.JIGSAW) continue;  // markers/connectors stripped
                    int x = bs.getX();
                    int y = bs.getY();
                    int z = bs.getZ();
                    if (x < 0 || x >= sx || y < 0 || y >= sy || z < 0 || z >= sz) continue; // defensive
                    int gx = RoomTransform.rotateX(x, z, sx, sz, r);
                    int gz = RoomTransform.rotateZ(x, z, sx, sz, r);
                    if (gx < 0 || gx >= rsx || y >= rsy || gz < 0 || gz >= rsz) continue;
                    BlockData d = bs.getBlockData().clone();
                    if (r != StructureRotation.NONE) d.rotate(r);
                    blocks[gx][y][gz] = d;
                }
            }
        }
        return new Snap(pr.originX(), pr.originY(), pr.originZ(), rsx, rsy, rsz, blocks);
    }

    /** A single placed room's rotated, marker-stripped voxel snapshot at a world origin. */
    private static final class Snap {
        final int minX;
        final int minY;
        final int minZ;
        final int sizeX;
        final int sizeY;
        final int sizeZ;
        final BlockData[][][] blocks;

        Snap(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, BlockData[][][] blocks) {
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.sizeX = sizeX;
            this.sizeY = sizeY;
            this.sizeZ = sizeZ;
            this.blocks = blocks;
        }

        boolean contains(int wx, int wy, int wz) {
            return wx >= minX && wx < minX + sizeX
                    && wy >= minY && wy < minY + sizeY
                    && wz >= minZ && wz < minZ + sizeZ;
        }
    }
}
