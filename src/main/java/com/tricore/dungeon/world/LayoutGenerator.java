package com.tricore.dungeon.world;

import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.def.DungeonDefinition;
import com.tricore.dungeon.def.DungeonLayout;
import com.tricore.dungeon.def.RoomPlan;
import com.tricore.dungeon.def.RoomType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Seed-deterministic room-graph planner ({@code dungeons-design.md} §4, roadmap P3). {@code plan(def, difficulty,
 * seed)} draws a run from the dungeon's {@link RoomPlan} + the {@link DifficultyDef}, always beginning with
 * {@link RoomType#ENTRANCE} and ending with {@link RoomType#BOSS}. Same {@code (def, difficulty, seed)} → identical
 * layout (records + previews + a re-created instance all reproduce it).
 *
 * <p>Composition per run:
 * <ul>
 *   <li><b>difficulty-driven</b>: {@code elite} count in {@code [eliteMin, eliteMax]}, {@code rest} = {@code
 *       restRooms}, one {@code rare} room rolled at {@code rareRoomChance};</li>
 *   <li><b>author-guaranteed</b>: each quota's {@code min} (combat/objective/puzzle/traversal/treasure);</li>
 *   <li><b>weighted fill</b> to the target total (in {@code [minRooms, maxRooms]}), honouring per-type {@code max}
 *       with {@link RoomType#COMBAT} as the always-available backbone.</li>
 * </ul>
 * The middle is then deterministically shuffled; entrance + boss are pinned. Pure — no Bukkit — so it is fully
 * unit-testable.
 */
public final class LayoutGenerator {

    private LayoutGenerator() {}

    public static DungeonLayout plan(DungeonDefinition def, DifficultyDef difficulty, long seed) {
        Random r = new Random(mix(seed, def.id(), difficulty));
        RoomPlan plan = def.roomPlan();
        List<RoomType> middle = new ArrayList<>();

        // 1. difficulty-driven rooms
        int eliteMin = Math.max(0, difficulty.eliteMin());
        int eliteMax = Math.max(eliteMin, difficulty.eliteMax());
        int elites = eliteMin + (eliteMax > eliteMin ? r.nextInt(eliteMax - eliteMin + 1) : 0);
        for (int i = 0; i < elites; i++) middle.add(RoomType.ELITE);
        for (int i = 0; i < Math.max(0, difficulty.restRooms()); i++) middle.add(RoomType.REST);
        if (r.nextDouble() < difficulty.rareRoomChance()) middle.add(RoomType.RARE);

        // 2. author-guaranteed minimums
        for (Map.Entry<RoomType, RoomPlan.Quota> e : plan.quotas().entrySet()) {
            for (int i = 0; i < Math.max(0, e.getValue().min()); i++) middle.add(e.getKey());
        }

        // 3. weighted fill to a target total (entrance + boss are the +2), never dropping guaranteed rooms
        int lo = Math.max(2, plan.minRooms());
        int hi = Math.max(lo, plan.maxRooms());
        int target = lo + (hi > lo ? r.nextInt(hi - lo + 1) : 0);
        int needMiddle = Math.max(middle.size(), target - 2);
        Map<RoomType, Integer> counts = new EnumMap<>(RoomType.class);
        for (RoomType t : middle) counts.merge(t, 1, Integer::sum);
        while (middle.size() < needMiddle) {
            RoomType pick = weightedPick(plan, counts, r);
            if (pick == null) pick = RoomType.COMBAT; // backbone fallback when authored types are all at cap
            middle.add(pick);
            counts.merge(pick, 1, Integer::sum);
        }

        // 4. deterministic shuffle of the middle; pin entrance + boss
        Collections.shuffle(middle, r);
        List<DungeonLayout.Room> rooms = new ArrayList<>(middle.size() + 2);
        rooms.add(new DungeonLayout.Room(0, RoomType.ENTRANCE));
        int idx = 1;
        for (RoomType t : middle) rooms.add(new DungeonLayout.Room(idx++, t));
        rooms.add(new DungeonLayout.Room(idx, RoomType.BOSS));
        return new DungeonLayout(List.copyOf(rooms), seed);
    }

    /** Weighted pick among authored types that still have weight and headroom under their max, else null. */
    private static RoomType weightedPick(RoomPlan plan, Map<RoomType, Integer> counts, Random r) {
        List<RoomType> cand = new ArrayList<>();
        double total = 0;
        for (Map.Entry<RoomType, RoomPlan.Quota> e : plan.quotas().entrySet()) {
            RoomPlan.Quota q = e.getValue();
            int have = counts.getOrDefault(e.getKey(), 0);
            if (q.weight() > 0 && have < q.max()) {
                cand.add(e.getKey());
                total += q.weight();
            }
        }
        if (cand.isEmpty() || total <= 0) return null;
        double roll = r.nextDouble() * total;
        for (RoomType t : cand) {
            roll -= plan.quota(t).weight();
            if (roll <= 0) return t;
        }
        return cand.get(cand.size() - 1);
    }

    /** Deterministic seed mix so different dungeons/difficulties diverge while the same inputs always reproduce. */
    private static long mix(long seed, String dungeonId, DifficultyDef difficulty) {
        long h = seed * 1_000_003L;
        h = h * 31L + (dungeonId == null ? 0 : dungeonId.hashCode());
        h = h * 31L + (difficulty == null ? 0 : difficulty.order());
        return h;
    }
}
