package com.tricore.monument.blessing;

/**
 * The permanent, server-wide benefit unlocked by inserting a relic. Each constant is tied to one relic id; the
 * blessing is <b>active while (and only while) that relic is inserted in the Monument</b> and its config toggle
 * is on. The concrete effect and all tunable values live in {@code monument.yml → blessings.<relicId>.*} and are
 * applied/queried by {@link BlessingManager}; this enum is just the stable, queryable identity of each blessing.
 */
public enum Blessing {

    EXPLORATION("exploration", "Traveler's Blessing"),
    DRAGON("dragon", "Dragon's Vitality"),
    NETHER("nether", "Infernal Passage"),
    OCEAN("ocean", "Blessing of the Tides"),
    DEPTHS("depths", "Deepborn"),
    FORTUNE("fortune", "Fortune's Favor"),
    UNITY("unity", "Strength in Numbers"),
    // Internal id kept as "combat" so existing Monument data + pedestal/slot carry over; the relic is the Wanderer.
    COMBAT("combat", "Wanderer's Bargain"),
    ANCIENT("ancient", "Ancient Wisdom"),
    NATURE("nature", "Nature's Blessing"),
    TRIAL("trial", "Hero's Blessing");

    private final String relicId;
    private final String displayName;

    Blessing(String relicId, String displayName) {
        this.relicId = relicId;
        this.displayName = displayName;
    }

    public String relicId() {
        return relicId;
    }

    public String displayName() {
        return displayName;
    }

    /** @return the blessing tied to {@code relicId}, or null if that relic grants no blessing (e.g. {@code final}). */
    public static Blessing forRelic(String relicId) {
        for (Blessing b : values()) {
            if (b.relicId.equals(relicId)) return b;
        }
        return null;
    }
}
