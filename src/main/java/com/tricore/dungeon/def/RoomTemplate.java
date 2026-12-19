package com.tricore.dungeon.def;

import org.bukkit.NamespacedKey;
import org.bukkit.block.BlockFace;
import org.bukkit.block.structure.StructureRotation;

import java.util.List;
import java.util.Set;

/**
 * One hand-authored dungeon room: a registered {@code org.bukkit.structure.Structure} (loaded from a {@code .nbt})
 * plus the metadata a route needs to place it — its {@link RoomType}, footprint, the door/connection anchors an
 * adjacent room mates against, and the point/role {@link Marker}s that drive spawns/chests/objectives. Purely
 * descriptive and immutable; a {@link com.tricore.dungeon.world.RoomLibrary} builds one per {@code .nbt} + sidecar
 * YAML and a {@link com.tricore.dungeon.world.RoomRouteGenerator} composes placed copies of them into an arena.
 *
 * <p><b>Metadata encoding (rotation-safe).</b> Positions live inside the {@code .nbt} as {@code structure_block}s in
 * {@code DATA} usage mode (their {@code metadata} string is the role/connector token); the {@code RoomLibrary} reads
 * every DATA block's relative palette coordinate + metadata and then the paste <b>strips</b> the block so it never
 * appears in play. A {@link ConnectorSpec} is a DATA block tagged {@code connector:<facing>[:class[:size]]}; a
 * {@link MarkerSpec} is a DATA block whose metadata {@link Marker#parse(String) parses} to a {@link Marker} role
 * (e.g. {@code spawn:boss}, {@code party:spawn}, {@code objective:altars}). Everything non-positional (room type,
 * fill weight, allowed rotations, gate tags) lives in a thin sidecar {@code <room>.yml}.
 *
 * @param id                 the room id (its {@code .nbt} filename, lowercased) — unique within a family
 * @param family             the dungeon family folder it was loaded from ({@code crypt}…{@code vault})
 * @param type               the {@link RoomType} this room satisfies (from the sidecar)
 * @param structureKey       the {@link NamespacedKey} the structure is registered under with the StructureManager
 * @param sizeX              unrotated footprint X (blocks)
 * @param sizeY              unrotated footprint Y (blocks)
 * @param sizeZ              unrotated footprint Z (blocks)
 * @param connectors         parsed connector anchors (local, unrotated)
 * @param markers            parsed role markers (local, unrotated)
 * @param weight             relative selection weight when several templates match a room type
 * @param allowedRotations   the {@link StructureRotation}s a route may apply (defaults to all four)
 * @param gates              opaque gate tags from the sidecar (e.g. {@code pre-netherite}) — reserved for future use
 */
public record RoomTemplate(
        String id,
        String family,
        RoomType type,
        NamespacedKey structureKey,
        int sizeX,
        int sizeY,
        int sizeZ,
        List<ConnectorSpec> connectors,
        List<MarkerSpec> markers,
        double weight,
        Set<StructureRotation> allowedRotations,
        Set<String> gates) {

    /**
     * A door/connection anchor: a {@code DATA} structure block tagged {@code connector:<facing>[:class[:size]]}.
     * {@code facing} is the horizontal direction the doorway opens <b>outward</b> from the room (so two rooms mate
     * when their connector facings are opposite and the doorway cells are made adjacent). {@code connectionClass}
     * ({@code door} by default) and {@code sizeTag} (empty = wildcard) restrict which connectors may mate.
     *
     * @param x local X of the doorway cell (unrotated)
     * @param y local Y of the doorway cell (feet height above the room floor)
     * @param z local Z of the doorway cell (unrotated)
     */
    public record ConnectorSpec(int x, int y, int z, BlockFace facing, String connectionClass, String sizeTag) {}

    /**
     * A point/role marker: a {@code DATA} structure block whose metadata parses to a {@link Marker} (with any
     * trailing {@code :tag}). Coordinates are the marker cell (unrotated, relative to the room origin).
     */
    public record MarkerSpec(Marker role, String tag, int x, int y, int z) {}

    /** True if this template carries at least one marker with role {@code role}. */
    public boolean hasMarker(Marker role) {
        for (MarkerSpec m : markers) {
            if (m.role() == role) return true;
        }
        return false;
    }

    /** The number of connector anchors this template exposes. */
    public int connectorCount() {
        return connectors.size();
    }
}
