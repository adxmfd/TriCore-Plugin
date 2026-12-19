package com.tricore.monument;

/**
 * The five Monument progression stages. The numeric stage (0–4) is what's persisted and exposed via the
 * API; the thresholds that map an activated-relic count to a stage are configurable.
 */
public enum MonumentStage {

    DORMANT(0, "Dormant"),
    STAGE_I(1, "Stage I"),
    STAGE_II(2, "Stage II"),
    STAGE_III(3, "Stage III"),
    AWAKENED(4, "Fully Awakened");

    private final int index;
    private final String display;

    MonumentStage(int index, String display) {
        this.index = index;
        this.display = display;
    }

    public int index() {
        return index;
    }

    public String display() {
        return display;
    }

    /** Resolves the stage (0–4) for {@code count} activated relics against the four ascending thresholds. */
    public static int stageFor(int count, int[] thresholds) {
        int stage = 0;
        for (int i = 0; i < thresholds.length && i < 4; i++) {
            if (count >= thresholds[i]) stage = i + 1;
        }
        return stage;
    }

    public static MonumentStage byIndex(int index) {
        for (MonumentStage s : values()) {
            if (s.index == index) return s;
        }
        return DORMANT;
    }
}
