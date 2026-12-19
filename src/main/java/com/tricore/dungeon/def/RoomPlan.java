package com.tricore.dungeon.def;

import java.util.Map;

/**
 * A dungeon's room-mix plan ({@code canon/dungeons.md} §2): the total run length (room count) and, per
 * {@link RoomType}, the guaranteed minimum / cap / relative weight the {@link com.tricore.dungeon.world
 * .LayoutGenerator} honours when assembling a run. {@link RoomType#ENTRANCE} and {@link RoomType#BOSS} are
 * implicit (always exactly one each, first + last) and are NOT listed in {@code quotas}. {@link RoomType#ELITE},
 * {@link RoomType#REST} and {@link RoomType#RARE} are <b>difficulty-driven</b> (their counts come from
 * {@link DifficultyDef}), so they are also excluded from {@code quotas}; the quotas cover the dungeon-authored
 * backbone (combat/objective/puzzle/traversal/treasure/secret).
 *
 * @param minRooms total rooms per run (incl. entrance + boss), lower bound
 * @param maxRooms total rooms per run, upper bound
 * @param quotas   per-type min/max/weight for the author-controlled types
 */
public record RoomPlan(int minRooms, int maxRooms, Map<RoomType, Quota> quotas) {

    /** A single room type's allocation: guaranteed {@code min}, cap {@code max}, and fill {@code weight}. */
    public record Quota(int min, int max, double weight) {}

    /** The quota for {@code type}, or an empty (0/0/0) quota if the dungeon does not author that type. */
    public Quota quota(RoomType type) {
        Quota q = quotas.get(type);
        return q != null ? q : new Quota(0, 0, 0);
    }
}
