package com.tricore.faction.war;

/**
 * How a faction war is scored. {@link #KILLS} is auto-scored by TriCore; the others are structural
 * objectives whose score is fed in by admins / other events (a framework, not automated PvP).
 *
 * <p>Wars NEVER change block protection, PvP rules, or grief guards — a war is only a scoring overlay on top
 * of the server's normal rules. The town, Monument, roads and community builds stay protected.
 */
public enum WarObjective {
    /** +1 to the killer's faction each time it kills a member of the opposing faction (auto). */
    KILLS,
    /** Hold a location — scored manually / by future capture-point events. */
    CONTROL,
    /** Recover/deliver a relic objective — scored manually / by future events. */
    RELIC,
    /** Attack a target build within the rules — scored manually / by future events. */
    SIEGE;

    public static WarObjective fromString(String s, WarObjective fallback) {
        if (s == null) return fallback;
        try {
            return WarObjective.valueOf(s.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    /** True if TriCore scores this objective automatically (no admin bookkeeping needed). */
    public boolean isAutoScored() {
        return this == KILLS;
    }
}
