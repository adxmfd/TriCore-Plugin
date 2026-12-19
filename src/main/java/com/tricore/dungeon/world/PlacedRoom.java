package com.tricore.dungeon.world;

import com.tricore.dungeon.def.PlacedMarker;
import com.tricore.dungeon.def.RoomTemplate;
import org.bukkit.block.BlockFace;
import org.bukkit.block.structure.StructureRotation;

import java.util.ArrayList;
import java.util.List;

/**
 * A {@link RoomTemplate} placed into world space by the {@link RoomRouteGenerator}: a chosen {@link StructureRotation}
 * + a world origin (the min corner of the rotated footprint), from which the world AABB, the world-space connector
 * anchors (facing + doorway cell) and the world-space {@link PlacedMarker}s are derived once (all consistent via
 * {@link RoomTransform}). The route uses the connectors to mate rooms; the paste ({@link AuthoredRoomPlan}) reads the
 * origin/rotation to snapshot voxels; the engine records the markers + AABB on the instance.
 */
public final class PlacedRoom {

    private final int roomIndex;
    private final RoomTemplate template;
    private final StructureRotation rotation;
    private final int originX;
    private final int originY;
    private final int originZ;
    private final int sizeX; // rotated footprint
    private final int sizeY;
    private final int sizeZ;
    private final RoomPaster.Region aabb;
    private final List<PlacedConnector> connectors = new ArrayList<>();
    private final List<PlacedMarker> markers = new ArrayList<>();
    private int depth; // tree depth from the entrance (0 = entrance), assigned by the route generator on placement

    public PlacedRoom(int roomIndex, RoomTemplate template, StructureRotation rotation,
                      int originX, int originY, int originZ, String world) {
        this.roomIndex = roomIndex;
        this.template = template;
        this.rotation = rotation;
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        int sx = template.sizeX();
        int sz = template.sizeZ();
        this.sizeX = RoomTransform.rotatedSizeX(sx, sz, rotation);
        this.sizeY = template.sizeY();
        this.sizeZ = RoomTransform.rotatedSizeZ(sx, sz, rotation);
        this.aabb = new RoomPaster.Region(world, originX, originY, originZ,
                originX + sizeX - 1, originY + sizeY - 1, originZ + sizeZ - 1);
        // Connectors are built in template order so their index matches template.connectors() (mate-consuming relies
        // on that alignment). Each is rotated + translated into world space.
        for (RoomTemplate.ConnectorSpec c : template.connectors()) {
            int rlx = RoomTransform.rotateX(c.x(), c.z(), sx, sz, rotation);
            int rlz = RoomTransform.rotateZ(c.x(), c.z(), sx, sz, rotation);
            BlockFace f = RoomTransform.rotateFace(c.facing(), rotation);
            connectors.add(new PlacedConnector(originX + rlx, originY + c.y(), originZ + rlz,
                    f, c.connectionClass(), c.sizeTag()));
        }
        for (RoomTemplate.MarkerSpec m : template.markers()) {
            int rlx = RoomTransform.rotateX(m.x(), m.z(), sx, sz, rotation);
            int rlz = RoomTransform.rotateZ(m.x(), m.z(), sx, sz, rotation);
            markers.add(new PlacedMarker(m.role(), m.tag(), originX + rlx, originY + m.y(), originZ + rlz, roomIndex));
        }
    }

    public int roomIndex() {
        return roomIndex;
    }

    /** Tree depth from the entrance (0 = entrance). Set by the route generator; used to keep the boss at a deep leaf. */
    public int depth() {
        return depth;
    }

    public void setDepth(int depth) {
        this.depth = depth;
    }

    public RoomTemplate template() {
        return template;
    }

    public StructureRotation rotation() {
        return rotation;
    }

    public int originX() {
        return originX;
    }

    public int originY() {
        return originY;
    }

    public int originZ() {
        return originZ;
    }

    public int sizeX() {
        return sizeX;
    }

    public int sizeY() {
        return sizeY;
    }

    public int sizeZ() {
        return sizeZ;
    }

    public RoomPaster.Region aabb() {
        return aabb;
    }

    /** All connectors (aligned index-for-index with {@code template.connectors()}). */
    public List<PlacedConnector> connectors() {
        return connectors;
    }

    /** The connectors not yet consumed by a mate — the exits this room offers the next room. */
    public List<PlacedConnector> availableConnectors() {
        List<PlacedConnector> out = new ArrayList<>();
        for (PlacedConnector c : connectors) {
            if (!c.used) out.add(c);
        }
        return out;
    }

    /** The markers extracted from this placed room, in world space (defensive copy). */
    public List<PlacedMarker> markers() {
        return new ArrayList<>(markers);
    }

    /** A world-space connector anchor: doorway cell + outward facing + mate class/size, with a consumed flag. */
    public static final class PlacedConnector {
        private final int x;
        private final int y;
        private final int z;
        private final BlockFace facing;
        private final String connectionClass;
        private final String sizeTag;
        boolean used;

        PlacedConnector(int x, int y, int z, BlockFace facing, String connectionClass, String sizeTag) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.facing = facing;
            this.connectionClass = connectionClass;
            this.sizeTag = sizeTag;
        }

        public int x() {
            return x;
        }

        public int y() {
            return y;
        }

        public int z() {
            return z;
        }

        public BlockFace facing() {
            return facing;
        }

        public String connectionClass() {
            return connectionClass;
        }

        public String sizeTag() {
            return sizeTag;
        }

        public boolean used() {
            return used;
        }

        void setUsed(boolean used) {
            this.used = used;
        }
    }
}
