package com.tricore.dungeon.def;

import java.util.List;

/**
 * A concrete, seed-deterministic run assembled by {@link com.tricore.dungeon.world.LayoutGenerator}: the ordered
 * sequence of rooms from {@link RoomType#ENTRANCE} (first) to {@link RoomType#BOSS} (last). For the greybox engine
 * a {@link Room} carries only its type; when the structure-NBT room library lands a chosen template id is added
 * here (additive). Same {@code (definition, difficulty, seed)} → identical layout.
 *
 * @param rooms the ordered rooms (index 0 = entrance, last = boss)
 * @param seed  the seed the run was generated from (for records / reproduce / preview)
 */
public record DungeonLayout(List<Room> rooms, long seed) {

    /** One placed room in the run order. */
    public record Room(int index, RoomType type) {}

    public int size() {
        return rooms.size();
    }

    public Room get(int index) {
        return rooms.get(index);
    }

    public Room entrance() {
        return rooms.get(0);
    }

    public Room boss() {
        return rooms.get(rooms.size() - 1);
    }

    /** How many rooms of {@code type} the run contains. */
    public long count(RoomType type) {
        return rooms.stream().filter(r -> r.type() == type).count();
    }
}
