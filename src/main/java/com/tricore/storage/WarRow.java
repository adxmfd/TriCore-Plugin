package com.tricore.storage;

/**
 * A persisted faction war (only PREP/ACTIVE wars are stored; PENDING declarations are in-memory). The pair
 * ({@code factionA},{@code factionB}) is the primary key, canonicalised alphabetically by the war layer so a
 * pair maps to at most one row. {@code objective}/{@code state} are stored as their enum names.
 */
public record WarRow(String factionA, String factionB, String state, String objective,
                     long prepUntil, long activeUntil, int scoreA, int scoreB, int targetScore) {}
