package com.tricore.dungeon.world;

import com.tricore.dungeon.def.RoomTemplate;
import com.tricore.dungeon.def.RoomType;
import org.bukkit.block.BlockFace;

import java.util.List;

/**
 * The code-supplied metadata for the owner's hand-authored dungeon NBTs ({@code same-day} Phases 2/7/8). The owner
 * exported these structures via structure blocks (they live in {@code <world>/generated/tricore/structure/*.nbt}) but
 * did <b>not</b> embed {@code connector:}/{@code marker:} DATA blocks, so this class is the "thin metadata/sidecar
 * layer around the EXISTING NBT" — it declares each room's {@link RoomType}(s) and its 4-wide centred doorway
 * connectors (matching the standardized {@link com.tricore.dungeon.def.RoomArchetype} geometry the owner built to:
 * 16-wide → doorway at cells 6–9, 20/22/24-wide → centred 4-wide), WITHOUT touching the structures themselves.
 *
 * <p>The five universal rooms are {@link Entry#family() shared} (usable by every family); the four <b>Crypt</b>
 * signature rooms (every {@code crypt_}-prefixed NBT present on disk) and the five boss arenas are family-scoped.
 * {@link RoomLibrary} loads each named structure from the world export dir, reads its true footprint, and builds one
 * {@link RoomTemplate} per mapped type. Boss/chest/party spawn points are intentionally omitted — the combat layer
 * already falls back to the room centre / boss death location. (A fifth Crypt signature room the owner may add later
 * would slot in here as one more {@code crypt}-family {@link Entry}; the other four families draw on the shared pool.)
 *
 * <p><b>Family note:</b> {@code crypt_catacombs_crossroads.nbt} is a <b>Crypt</b> room (its {@code crypt_} prefix is
 * canonical) — a 4-way Crypt crossroads hub. It is NOT part of the Sculk Catacombs pool; the Catacombs family (like
 * Mines/Bastion/Vault) draws on the five shared universal rooms + its own boss arena until it receives its own
 * signature rooms.
 *
 * <p><b>{@code crypt_sunken_cistern} routing:</b> its inspected geometry (16×15×16) has a single 4-wide doorway on the
 * SOUTH wall whose opening bottom sits at local {@code y=2} (a two-block raised sill over the sunken water pool), not at
 * the standard {@code y=1}. Its connector is therefore declared at {@code y=2} (the actual entrance elevation, per the
 * "connector need not be at the room's lowest interior Y" rule). The router places every room floor-aligned at the slot
 * base Y and mates on facing/x/z (connector Y is not used for placement), so the cistern's raised sill becomes a natural
 * one-block threshold flush with the neighbour's floor, the 4-tall opening mates to the neighbour's air, and the
 * {@link AuthoredRoomPlan} neighbour-seal walls every other face — no void exposure, full traversal. No geometry edit.
 */
public final class AuthoredRooms {

    private AuthoredRooms() {}

    /** {@code null} family = a shared universal room usable by every dungeon; otherwise the owning family id. */
    public record Entry(String base, String family, List<RoomType> types, List<RoomTemplate.ConnectorSpec> connectors) {
        public boolean shared() {
            return family == null;
        }
    }

    private static RoomTemplate.ConnectorSpec con(int x, int y, int z, BlockFace facing) {
        return new RoomTemplate.ConnectorSpec(x, y, z, facing, "door", "");
    }

    /**
     * The catalog. Connectors are LOCAL (unrotated) doorway cells at floor+1 ({@code y=1}); the router rotates them.
     * Every mating is flush + the {@link AuthoredRoomPlan} neighbour-seals any doorway that ends up facing void, so a
     * connector cell only needs to sit inside its 4-wide doorway (exact centring is not required for safety).
     */
    public static final List<Entry> CATALOG = List.of(
            // ---- universal shared rooms (16³ except combat 20³) — 4-wide centred doorways at cells 6–9 / 8–11 ----
            new Entry("dungeon_straight", null,
                    List.of(RoomType.ENTRANCE, RoomType.TRAVERSAL, RoomType.PUZZLE, RoomType.REST, RoomType.TREASURE),
                    List.of(con(7, 1, 0, BlockFace.NORTH), con(7, 1, 15, BlockFace.SOUTH))),
            new Entry("dungeon_corner", null,
                    List.of(RoomType.TRAVERSAL, RoomType.PUZZLE, RoomType.OBJECTIVE, RoomType.SECRET),
                    List.of(con(15, 1, 7, BlockFace.EAST), con(7, 1, 15, BlockFace.SOUTH))),
            new Entry("dungeon_tjunction", null,
                    List.of(RoomType.COMBAT, RoomType.OBJECTIVE, RoomType.RARE),
                    List.of(con(0, 1, 7, BlockFace.WEST), con(15, 1, 7, BlockFace.EAST), con(7, 1, 15, BlockFace.SOUTH))),
            new Entry("dungeon_combat", null,
                    List.of(RoomType.COMBAT, RoomType.ELITE, RoomType.RARE),
                    List.of(con(9, 1, 0, BlockFace.NORTH), con(9, 1, 19, BlockFace.SOUTH))),
            new Entry("dungeon_deadend", null,
                    List.of(RoomType.TREASURE, RoomType.REST, RoomType.SECRET),
                    List.of(con(7, 1, 15, BlockFace.SOUTH))),

            // ---- Crypt signature rooms (all five carry the canonical crypt_ prefix and are CRYPT-family) ----
            new Entry("crypt_burial_hall", "crypt", List.of(RoomType.COMBAT),
                    List.of(con(9, 1, 0, BlockFace.NORTH), con(9, 1, 19, BlockFace.SOUTH))),  // 20³, doorways x8–11
            new Entry("crypt_reliquary_chamber", "crypt", List.of(RoomType.TREASURE),
                    List.of(con(7, 1, 15, BlockFace.SOUTH))),                                  // 16³, S dead-end
            // A 4-way CRYPT crossroads hub (NOT a Sculk Catacombs room — the crypt_ prefix is canonical).
            new Entry("crypt_catacombs_crossroads", "crypt", List.of(RoomType.COMBAT, RoomType.OBJECTIVE, RoomType.RARE),
                    List.of(con(7, 1, 0, BlockFace.NORTH), con(7, 1, 15, BlockFace.SOUTH),
                            con(0, 1, 7, BlockFace.WEST), con(15, 1, 7, BlockFace.EAST))),     // 16³, 4-way
            // Sunken water cistern (16×15×16): single SOUTH doorway x6–9, opening bottom at y=2 over a raised sill —
            // the connector sits at its true entrance elevation (y=2), not the room's lowest interior Y (the pool floor).
            new Entry("crypt_sunken_cistern", "crypt", List.of(RoomType.TREASURE, RoomType.REST, RoomType.SECRET),
                    List.of(con(7, 2, 15, BlockFace.SOUTH))),

            // ---- boss arenas (single S entrance; the rest of the perimeter is neighbour-sealed) ----
            new Entry("gravekeeper", "crypt", List.of(RoomType.BOSS), List.of(con(10, 1, 21, BlockFace.SOUTH))),      // 22³
            new Entry("broodmother", "mines", List.of(RoomType.BOSS), List.of(con(10, 1, 21, BlockFace.SOUTH))),      // 22³
            new Entry("emberwarden", "bastion", List.of(RoomType.BOSS), List.of(con(11, 1, 23, BlockFace.SOUTH))),    // 24³
            new Entry("hollow", "catacombs", List.of(RoomType.BOSS), List.of(con(11, 1, 23, BlockFace.SOUTH))),       // 24³
            new Entry("voidkeeper", "vault", List.of(RoomType.BOSS), List.of(con(11, 1, 23, BlockFace.SOUTH))));      // 24³
}
