package com.tricore.dungeon.def;

import java.util.Locale;

/**
 * The one canonical room-type taxonomy for ALL dungeons ({@code canon/dungeons.md} §2). A dungeon expresses its
 * identity through <i>which</i> types it weights and <i>how</i> it themes each — the taxonomy itself is fixed.
 * {@link com.tricore.dungeon.world.LayoutGenerator} draws a run from this pool honouring per-type counts/weights,
 * always beginning with {@link #ENTRANCE} and ending with {@link #BOSS}.
 */
public enum RoomType {

    /** Fixed opening staging room; party spawn, no threat. Always first, exactly one. */
    ENTRANCE(true, false),
    /** Standard cleared-to-proceed fight vs. finite trash — the run's backbone. */
    COMBAT(false, false),
    /** A tougher gated fight built around a promoted {@code DungeonElite}. */
    ELITE(false, false),
    /** Non-kill goal: defend / escort / activate / survive-timer. */
    OBJECTIVE(false, false),
    /** Non-combat solve (levers / pressure / pattern / spatial) gating progress or loot. */
    PUZZLE(false, false),
    /** Movement / hazard room: parkour, gaps, environmental danger; light or no combat. */
    TRAVERSAL(false, false),
    /** Reward room: loot chest(s) / a bonus cache; little or no threat. */
    TREASURE(false, false),
    /** Safe breather: heal / regroup / loadout swap; no threat, no timer. */
    REST(false, false),
    /** Low-weight special room (unusual encounter/reward), rolled by chance per run. */
    RARE(false, false),
    /** Hidden room found via discovery (noise/switch/hidden door); optional bonus loot; tracked for collections. */
    SECRET(false, false),
    /** Terminal arena for the dungeon boss + reward chest; the run completes here. Always last, exactly one. */
    BOSS(false, true);

    private final boolean start;
    private final boolean terminal;

    RoomType(boolean start, boolean terminal) {
        this.start = start;
        this.terminal = terminal;
    }

    /** The lowercase config/marker id (e.g. {@code "combat"}). */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** True for {@link #ENTRANCE} — the always-first room. */
    public boolean isStart() {
        return start;
    }

    /** True for {@link #BOSS} — the always-last room where the run completes. */
    public boolean isTerminal() {
        return terminal;
    }

    /** Parses a lowercase/any-case type id; returns null if it is not a canon room type. */
    public static RoomType fromId(String id) {
        if (id == null) return null;
        try {
            return valueOf(id.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
