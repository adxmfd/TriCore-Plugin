package com.tricore.dungeon.def;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * A reusable dungeon room GEOMETRY role ({@code dungeon-combat} spec Part 7) — the connector layout a room presents,
 * independent of theme. Dungeon-specific builds provide themed structure-NBT variants (e.g. {@code crypt_combat},
 * {@code mines_combat}) that all share the SAME standardized, rotation-symmetric connector geometry defined here, so
 * any variant can slot into any route position for its role. Pure data — no Bukkit.
 *
 * <p>Standardized connector geometry: a doorway is always {@link #DOORWAY_WIDTH} (4) blocks wide and CENTERED on its
 * edge, so it is invariant under 90° rotation. For a 16-wide room that is {@code 6 | 4 | 6}; for a 20-wide room
 * {@code 8 | 4 | 8}. {@link ConnectorSide} makes the doorway set rotate with the room.
 */
public enum RoomArchetype {

    /** Two opposite doorways — a pass-through passage. Usually lighter combat / ambush. */
    STRAIGHT(EnumSet.of(ConnectorSide.NORTH, ConnectorSide.SOUTH)),
    /** Two adjacent doorways — a 90° routing chamber. Ambush or a small encounter. */
    CORNER(EnumSet.of(ConnectorSide.NORTH, ConnectorSide.EAST)),
    /** Three doorways — a branching junction (one route optional). Moderate encounter. */
    T_JUNCTION(EnumSet.of(ConnectorSide.NORTH, ConnectorSide.EAST, ConnectorSide.WEST)),
    /** Two opposite doorways with open floor — the largest regular encounter (elites can spawn). */
    COMBAT(EnumSet.of(ConnectorSide.NORTH, ConnectorSide.SOUTH)),
    /** One doorway — a dead-end side vault: loot / elite / miniboss / objective / shrine / secret. */
    DEAD_END(EnumSet.of(ConnectorSide.NORTH));

    /** Every doorway is exactly this many blocks wide (spec Part 7). */
    public static final int DOORWAY_WIDTH = 4;

    private final Set<ConnectorSide> connectors;

    RoomArchetype(Set<ConnectorSide> connectors) {
        this.connectors = connectors;
    }

    /** The doorway edges this archetype exposes (at rotation 0). */
    public Set<ConnectorSide> connectors() {
        return EnumSet.copyOf(connectors);
    }

    /** The connector edges after {@code quarterTurns} 90° clockwise rotations. */
    public Set<ConnectorSide> connectors(int quarterTurns) {
        EnumSet<ConnectorSide> out = EnumSet.noneOf(ConnectorSide.class);
        for (ConnectorSide s : connectors) out.add(s.rotate(quarterTurns));
        return out;
    }

    /** How many doorways this archetype has. */
    public int connectorCount() {
        return connectors.size();
    }

    /** True for the single-connector dead-end (a.k.a. side vault). */
    public boolean isSideVault() {
        return this == DEAD_END;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ standardized doorway geometry

    /**
     * The wall run on each side of a centered doorway for a square room of {@code footprint} blocks: {@code (F-4)/2}
     * (6 for 16, 8 for 20). This is also the 0-based offset from an edge's start to where the doorway begins.
     *
     * @throws IllegalArgumentException if the footprint cannot host a centered 4-wide doorway (too small or odd, which
     *                                  would make the two wall runs unequal and break rotation symmetry)
     */
    public static int wallLength(int footprint) {
        if (!supportsFootprint(footprint)) {
            throw new IllegalArgumentException("footprint " + footprint + " cannot host a centered "
                    + DOORWAY_WIDTH + "-wide doorway (needs an even width ≥ " + (DOORWAY_WIDTH + 2) + ")");
        }
        return (footprint - DOORWAY_WIDTH) / 2;
    }

    /** The 0-based offset along an edge where the centered doorway starts (== {@link #wallLength(int)}). */
    public static int doorwayStart(int footprint) {
        return wallLength(footprint);
    }

    /** True if {@code footprint} can host a centered, rotation-symmetric 4-wide doorway (even and ≥ 6). */
    public static boolean supportsFootprint(int footprint) {
        return footprint >= DOORWAY_WIDTH + 2 && footprint % 2 == 0;
    }

    /** Parse a lowercase/any-case id ({@code side_vault} maps to {@link #DEAD_END}); null if unknown. */
    public static RoomArchetype fromId(String id) {
        if (id == null) return null;
        String k = id.trim().toUpperCase(Locale.ROOT);
        if (k.equals("SIDE_VAULT")) return DEAD_END;
        try {
            return valueOf(k);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** A sensible default archetype for a {@link RoomType} (themed NBT variants may override the theme, not the role). */
    public static RoomArchetype defaultFor(RoomType type) {
        if (type == null) return STRAIGHT;
        return switch (type) {
            case COMBAT, ELITE, OBJECTIVE -> COMBAT;
            case BOSS -> COMBAT;
            case TREASURE, REST, SECRET, RARE -> DEAD_END;
            case TRAVERSAL -> STRAIGHT;
            case PUZZLE -> CORNER;
            case ENTRANCE -> STRAIGHT;
        };
    }
}
