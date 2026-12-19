package com.tricore.faction;

/**
 * Diplomatic stance one faction holds toward another. NEUTRAL is the default and is not persisted.
 *
 * <ul>
 *   <li>{@link #ALLY} — mutually accepted friendship (stored on both sides).</li>
 *   <li>{@link #RIVAL} — a social/competitive rivalry. It carries NO mechanical effect: it never enables
 *       PvP or griefing. War (a temporary, mutually-declared event) is tracked separately by the war system.</li>
 * </ul>
 *
 * <p>The legacy {@code ENEMY} value (from before rivalries replaced enemies) maps to {@link #RIVAL}.
 */
public enum Relation {
    NEUTRAL,
    ALLY,
    RIVAL;

    public static Relation fromString(String s) {
        if (s == null) return NEUTRAL;
        String v = s.trim().toUpperCase(java.util.Locale.ROOT);
        if (v.equals("ENEMY")) return RIVAL; // legacy stored value
        try {
            return Relation.valueOf(v);
        } catch (IllegalArgumentException e) {
            return NEUTRAL;
        }
    }
}
