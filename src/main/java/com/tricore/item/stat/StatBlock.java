package com.tricore.item.stat;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The ordered stat block shown near the top of an item's lore (presentation.md §1). Only stats the item
 * actually has are present — there are no zero lines. Insertion order is the display order, so callers add
 * stats in the canon sequence (Damage, Attack Speed, Health, Armor, Armor Toughness — the redesign-trimmed
 * {@link ItemStat} set; the old generic RPG stats are removed). Built once at item-definition time.
 */
public final class StatBlock {

    private final Map<ItemStat, Double> stats = new LinkedHashMap<>();

    private StatBlock() {}

    /** An empty stat block (inert items). */
    public static StatBlock empty() {
        return new StatBlock();
    }

    public static StatBlock of() {
        return new StatBlock();
    }

    /** Add (or replace) a stat, in display order. Returns this for chaining. */
    public StatBlock with(ItemStat stat, double value) {
        stats.put(stat, value);
        return this;
    }

    public boolean isEmpty() {
        return stats.isEmpty();
    }

    /** The stats in display (insertion) order — unmodifiable. */
    public Map<ItemStat, Double> entries() {
        return Collections.unmodifiableMap(stats);
    }
}
