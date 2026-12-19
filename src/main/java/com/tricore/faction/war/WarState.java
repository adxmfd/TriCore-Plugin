package com.tricore.faction.war;

/**
 * Lifecycle of a faction war. PENDING declarations live only in memory (they expire on restart); once
 * mutually accepted a war is persisted as PREP, becomes ACTIVE when the prep window elapses, and is
 * removed when it ENDs (the result is written to each faction's history log).
 */
public enum WarState {
    PENDING, // one side declared, awaiting the other's acceptance (in-memory only)
    PREP,    // accepted; a countdown before objectives start counting
    ACTIVE,  // objectives are being scored
    ENDED;   // finished (removed from storage; kept only transiently for the end announcement)

    public static WarState fromString(String s) {
        if (s == null) return PENDING;
        try {
            return WarState.valueOf(s.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return PENDING;
        }
    }
}
