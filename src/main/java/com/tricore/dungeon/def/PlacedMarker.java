package com.tricore.dungeon.def;

/**
 * A {@link Marker} extracted from a placed room at paste time: its role + tag and its <b>world</b> block position
 * (rotation + translation already applied), plus the run-room index it belongs to. The dungeon engine records these
 * on the {@link com.tricore.dungeon.instance.DungeonInstance} so the combat layer can drive marker-anchored spawns
 * (party spawn, trash/elite packs, boss + adds, loot/reward chests, objectives) instead of the procedural greybox
 * geometry. Purely a value — no Bukkit types, so it is unit-testable.
 *
 * @param role      the marker role (e.g. {@link Marker#SPAWN_BOSS})
 * @param tag       any trailing {@code :tag} carried by the marker (e.g. {@code altars}); "" when none
 * @param x         world block X of the marker cell
 * @param y         world block Y of the marker cell (feet height; the marker block itself is stripped to air)
 * @param z         world block Z of the marker cell
 * @param roomIndex the run-room index (0 = entrance … last = boss) this marker was extracted from
 */
public record PlacedMarker(Marker role, String tag, int x, int y, int z, int roomIndex) {

    /** The block centre as world coordinates (for spawning entities standing on the marked cell). */
    public double centerX() {
        return x + 0.5;
    }

    public double centerZ() {
        return z + 0.5;
    }
}
