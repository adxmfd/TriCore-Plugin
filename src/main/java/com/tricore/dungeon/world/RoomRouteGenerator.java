package com.tricore.dungeon.world;

import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.def.DifficultyRegistry;
import com.tricore.dungeon.def.DungeonDefinition;
import com.tricore.dungeon.def.DungeonLayout;
import com.tricore.dungeon.def.Marker;
import com.tricore.dungeon.def.PlacedMarker;
import com.tricore.dungeon.def.RoomTemplate;
import com.tricore.dungeon.def.RoomType;
import com.tricore.dungeon.instance.InstanceSlot;
import org.bukkit.block.BlockFace;
import org.bukkit.block.structure.StructureRotation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

/**
 * Turns the geometry-free type sequence from {@link LayoutGenerator} into a concrete, non-overlapping arrangement of
 * hand-authored rooms (roadmap P3 "authored rooms"; same-day branching). Room 0 (the entrance) is placed at a fixed
 * slot-centred origin; each subsequent room is attached to an unused exit connector of ANY previously placed room (a
 * connected branching tree, not a single chain) by choosing a matching
 * {@link RoomTemplate}, an entry connector, and the {@link StructureRotation} that makes the two connector facings
 * <b>opposite</b> and their doorway cells <b>adjacent</b> (contiguous, no void gap). Every placement is validated
 * against the slot footprint and against all previously placed room AABBs (overlap-free), with backtracking over
 * connectors / templates / rotations. The whole search is seeded from {@code layout.seed()} so the same run
 * reproduces byte-for-byte (records, previews, and a re-created instance all agree).
 *
 * <p>Pure geometry — no Bukkit world access — so it runs headless for {@code /tricore dungeon preview}. The union of
 * placed room AABBs is the arena region (geofence + CLEANING bounds); the {@link Marker#PARTY_SPAWN} marker in the
 * entrance room (or its centre) is the party spawn.
 */
public final class RoomRouteGenerator {

    /** Inset from the slot footprint edges (blocks) so the arena keeps a void moat inside its slot. */
    public static final int SLOT_INSET = 8;
    /** Hard ceiling on placement attempts so a pathological family can never spin the main thread — fall back instead. */
    private static final int MAX_STEPS = 200_000;

    private RoomRouteGenerator() {}

    /** The outcome of a route attempt: success carries the placed rooms + derived geometry; failure carries a reason. */
    public record Result(boolean ok, String failure, List<PlacedRoom> rooms, RoomPaster.Region union,
                         double[] spawn, Map<Integer, List<PlacedMarker>> markersByRoom,
                         List<RoomPaster.Region> roomAabbs) {

        public static Result fail(String why) {
            return new Result(false, why, List.of(), null, null, Map.of(), List.of());
        }
    }

    /**
     * The set of {@link RoomType}s that could appear in a run of {@code def} across every difficulty — the types a
     * family must supply at least one template for to be considered a complete authored set. Always includes
     * ENTRANCE, BOSS and COMBAT; adds each authored quota type; adds ELITE/REST/RARE if any difficulty can roll them.
     */
    public static Set<RoomType> requiredTypes(DungeonDefinition def, DifficultyRegistry difficulties) {
        Set<RoomType> req = EnumSet.of(RoomType.ENTRANCE, RoomType.BOSS, RoomType.COMBAT);
        if (def != null && def.roomPlan() != null && def.roomPlan().quotas() != null) {
            def.roomPlan().quotas().forEach((t, q) -> {
                if (q != null && (q.min() > 0 || q.max() > 0 || q.weight() > 0)) req.add(t);
            });
        }
        if (difficulties != null) {
            for (String id : DifficultyRegistry.ORDER) {
                DifficultyDef d = difficulties.get(id);
                if (d == null) continue;
                if (d.eliteMax() > 0) req.add(RoomType.ELITE);
                if (d.restRooms() > 0) req.add(RoomType.REST);
                if (d.rareRoomChance() > 0) req.add(RoomType.RARE);
            }
        }
        return req;
    }

    /**
     * Route {@code layout} into {@code slot} using {@code library}'s templates for {@code def}'s family. Returns a
     * failure Result (never throws) if a required room type has no template or no overlap-free placement fits — the
     * caller then falls back to the greybox path.
     */
    public static Result generate(DungeonLayout layout, RoomLibrary library, DungeonDefinition def,
                                  InstanceSlot slot, String world) {
        if (library == null || def == null || slot == null) return Result.fail("missing route inputs");
        return generate(layout, t -> library.templates(def.id(), t), def.id(),
                slot.originX(), slot.originY(), slot.originZ(), slot.footprint(), slot.height(), world);
    }

    /**
     * Bukkit-free core: route {@code layout} using a {@code templates} provider (type → candidate {@link RoomTemplate}s)
     * within a raw slot box. Same behaviour as the library overload but headless-testable — the router only reads
     * template geometry (connectors/size/rotations), never the structure voxels.
     */
    public static Result generate(DungeonLayout layout, Function<RoomType, List<RoomTemplate>> templates, String familyId,
                                  int slotOriginX, int slotOriginY, int slotOriginZ, int footprint, int height, String world) {
        if (layout == null || templates == null || familyId == null) {
            return Result.fail("missing route inputs");
        }
        int n = layout.size();
        if (n < 2) return Result.fail("layout has fewer than 2 rooms");
        for (DungeonLayout.Room room : layout.rooms()) {
            if (templates.apply(room.type()).isEmpty()) {
                return Result.fail("no authored template for room type '" + room.type().id() + "' in family '"
                        + familyId + "'");
            }
        }

        Ctx c = new Ctx(layout, templates, familyId, world, layout.seed(),
                slotOriginX + SLOT_INSET, slotOriginX + footprint - 1 - SLOT_INSET,
                slotOriginZ + SLOT_INSET, slotOriginZ + footprint - 1 - SLOT_INSET,
                slotOriginY, slotOriginY + height - 1, n);

        if (!place(c, 0)) {
            return Result.fail(c.budgetExhausted
                    ? "route search exceeded its step budget (layout too dense for the slot)"
                    : "no overlap-free authored layout fits the slot footprint");
        }

        RoomPaster.Region union = union(c.placed, world);
        double[] spawn = spawnOf(c.placed[0]);
        Map<Integer, List<PlacedMarker>> markers = new HashMap<>();
        List<RoomPaster.Region> aabbs = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            markers.put(i, c.placed[i].markers());
            aabbs.add(c.placed[i].aabb());
        }
        return new Result(true, null, List.of(c.placed), union, spawn, markers, aabbs);
    }

    // ------------------------------------------------------------------ backtracking search

    private static final class Ctx {
        final DungeonLayout layout;
        final Function<RoomType, List<RoomTemplate>> templates;
        final String familyId;
        final String world;
        final long seed;
        final int uMinX;
        final int uMaxX;
        final int uMinZ;
        final int uMaxZ;
        final int baseY;
        final int maxY;
        final PlacedRoom[] placed;
        final int[] depth; // tree depth of each placed room (entrance = 0) — used to keep the boss at a deep leaf
        int steps;
        boolean budgetExhausted;

        Ctx(DungeonLayout layout, Function<RoomType, List<RoomTemplate>> templates, String familyId, String world, long seed,
            int uMinX, int uMaxX, int uMinZ, int uMaxZ, int baseY, int maxY, int n) {
            this.layout = layout;
            this.templates = templates;
            this.familyId = familyId;
            this.world = world;
            this.seed = seed;
            this.uMinX = uMinX;
            this.uMaxX = uMaxX;
            this.uMinZ = uMinZ;
            this.uMaxZ = uMaxZ;
            this.baseY = baseY;
            this.maxY = maxY;
            this.placed = new PlacedRoom[n];
            this.depth = new int[n];
        }
    }

    /** A candidate attach point: a free connector plus the index (and thus depth) of the room that owns it. */
    private record Exit(int owner, PlacedRoom.PlacedConnector connector) {}

    private static boolean place(Ctx c, int index) {
        if (index >= c.placed.length) return true;
        if (c.budgetExhausted) return false;
        RoomType type = c.layout.get(index).type();
        List<RoomTemplate> templates = shuffled(c.templates.apply(type), c.seed, index, 1);

        if (index == 0) {
            for (RoomTemplate t : templates) {
                for (StructureRotation r : rotations(t, c.seed, index)) {
                    if (++c.steps > MAX_STEPS) {
                        c.budgetExhausted = true;
                        return false;
                    }
                    int rsx = RoomTransform.rotatedSizeX(t.sizeX(), t.sizeZ(), r);
                    int rsz = RoomTransform.rotatedSizeZ(t.sizeX(), t.sizeZ(), r);
                    int ox = (c.uMinX + c.uMaxX) / 2 - rsx / 2;
                    int oz = (c.uMinZ + c.uMaxZ) / 2 - rsz / 2;
                    PlacedRoom pr = new PlacedRoom(0, t, r, ox, c.baseY, oz, c.world);
                    if (!withinSlot(pr, c)) continue;
                    c.placed[0] = pr;
                    if (place(c, 1)) return true;
                    c.placed[0] = null;
                    if (c.budgetExhausted) return false;
                }
            }
            return false;
        }

        // Branching: attach this room to a free connector of ANY already-placed room (not just index-1), so multi-exit
        // rooms (T-junctions, crossroads, the 2-way entrance) actually spawn side branches instead of a single snake.
        // The result is a connected tree rooted at the entrance; every room is reachable and backtracking guarantees
        // an overlap-free fit. Leftover connectors are wall-sealed at paste (AuthoredRoomPlan) so none opens to void.
        // The BOSS room prefers the DEEPEST available parent so it stays at the end of the run (never one doorway from
        // the entrance, which would let players walk straight into the fight and skip the dungeon).
        List<Exit> allExits = new ArrayList<>();
        for (int j = 0; j < index; j++) {
            if (c.placed[j] != null) {
                for (PlacedRoom.PlacedConnector conn : c.placed[j].availableConnectors()) allExits.add(new Exit(j, conn));
            }
        }
        Collections.shuffle(allExits, new Random(mix(c.seed, index, 3)));
        if (type == RoomType.BOSS) {
            allExits.sort((a, b) -> Integer.compare(c.depth[b.owner()], c.depth[a.owner()])); // stable: deepest parent first
        }
        for (Exit ex : allExits) {
            PlacedRoom.PlacedConnector exit = ex.connector();
            BlockFace need = exit.facing().getOppositeFace();
            for (RoomTemplate t : templates) {
                List<RoomTemplate.ConnectorSpec> specs = t.connectors();
                for (int ci = 0; ci < specs.size(); ci++) {
                    RoomTemplate.ConnectorSpec entry = specs.get(ci);
                    for (StructureRotation r : rotations(t, c.seed, index)) {
                        if (++c.steps > MAX_STEPS) {
                            c.budgetExhausted = true;
                            return false;
                        }
                        if (RoomTransform.rotateFace(entry.facing(), r) != need) continue;
                        if (!mate(exit, entry)) continue;
                        int rlx = RoomTransform.rotateX(entry.x(), entry.z(), t.sizeX(), t.sizeZ(), r);
                        int rlz = RoomTransform.rotateZ(entry.x(), entry.z(), t.sizeX(), t.sizeZ(), r);
                        int ox = (exit.x() + exit.facing().getModX()) - rlx;
                        int oz = (exit.z() + exit.facing().getModZ()) - rlz;
                        PlacedRoom pr = new PlacedRoom(index, t, r, ox, c.baseY, oz, c.world);
                        if (!withinSlot(pr, c)) continue;
                        if (overlapsAny(pr, c.placed, index)) continue;
                        // Accept: consume the two mated connectors (parent's exit + this room's entry) + record depth.
                        exit.setUsed(true);
                        PlacedRoom.PlacedConnector entryPlaced = pr.connectors().get(ci); // index-aligned by construction
                        entryPlaced.setUsed(true);
                        c.placed[index] = pr;
                        c.depth[index] = c.depth[ex.owner()] + 1;
                        pr.setDepth(c.depth[index]);
                        if (place(c, index + 1)) return true;
                        // Undo.
                        c.placed[index] = null;
                        entryPlaced.setUsed(false);
                        exit.setUsed(false);
                        if (c.budgetExhausted) return false;
                    }
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ geometry helpers

    /** Two connectors mate when their connection classes match and their size tags are compatible (empty = wildcard). */
    private static boolean mate(PlacedRoom.PlacedConnector exit, RoomTemplate.ConnectorSpec entry) {
        if (!exit.connectionClass().equalsIgnoreCase(entry.connectionClass())) return false;
        String a = exit.sizeTag();
        String b = entry.sizeTag();
        return a.isEmpty() || b.isEmpty() || a.equalsIgnoreCase(b);
    }

    private static boolean withinSlot(PlacedRoom pr, Ctx c) {
        RoomPaster.Region a = pr.aabb();
        return a.minX() >= c.uMinX && a.maxX() <= c.uMaxX
                && a.minZ() >= c.uMinZ && a.maxZ() <= c.uMaxZ
                && a.minY() >= c.baseY && a.maxY() <= c.maxY;
    }

    private static boolean overlapsAny(PlacedRoom pr, PlacedRoom[] placed, int upTo) {
        for (int i = 0; i < upTo; i++) {
            if (placed[i] != null && overlaps(pr.aabb(), placed[i].aabb())) return true;
        }
        return false;
    }

    /** Inclusive AABB intersection test. Flush-adjacent rooms (shared face between blocks) do NOT overlap. */
    private static boolean overlaps(RoomPaster.Region a, RoomPaster.Region b) {
        return a.minX() <= b.maxX() && b.minX() <= a.maxX()
                && a.minY() <= b.maxY() && b.minY() <= a.maxY()
                && a.minZ() <= b.maxZ() && b.minZ() <= a.maxZ();
    }

    private static RoomPaster.Region union(PlacedRoom[] placed, String world) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (PlacedRoom pr : placed) {
            RoomPaster.Region a = pr.aabb();
            minX = Math.min(minX, a.minX());
            minY = Math.min(minY, a.minY());
            minZ = Math.min(minZ, a.minZ());
            maxX = Math.max(maxX, a.maxX());
            maxY = Math.max(maxY, a.maxY());
            maxZ = Math.max(maxZ, a.maxZ());
        }
        return new RoomPaster.Region(world, minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Party spawn: the entrance room's {@link Marker#PARTY_SPAWN}, else its AABB centre one block above the floor. */
    private static double[] spawnOf(PlacedRoom entrance) {
        for (PlacedMarker m : entrance.markers()) {
            if (m.role() == Marker.PARTY_SPAWN) return new double[]{m.centerX(), m.y(), m.centerZ()};
        }
        RoomPaster.Region a = entrance.aabb();
        return new double[]{(a.minX() + a.maxX()) / 2.0 + 0.5, a.minY() + 1, (a.minZ() + a.maxZ()) / 2.0 + 0.5};
    }

    // ------------------------------------------------------------------ seeded ordering

    private static List<RoomTemplate> shuffled(List<RoomTemplate> in, long seed, int index, int salt) {
        List<RoomTemplate> out = new ArrayList<>(in);
        Collections.shuffle(out, new Random(mix(seed, index, salt)));
        return out;
    }

    private static List<StructureRotation> rotations(RoomTemplate t, long seed, int index) {
        List<StructureRotation> out = new ArrayList<>(t.allowedRotations());
        if (out.isEmpty()) out.add(StructureRotation.NONE);
        Collections.shuffle(out, new Random(mix(seed, index, 2)));
        return out;
    }

    private static long mix(long seed, int index, int salt) {
        long h = seed * 1_000_003L + index;
        h = h * 31L + salt;
        h ^= (h >>> 29);
        return h;
    }
}
