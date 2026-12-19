package com.tricore.storage;

/**
 * One entry in a faction's history log. {@code type} is a short uppercase category (e.g. {@code RELIC},
 * {@code ADMIN}, {@code RELATION}); {@code actor} is the player/admin name that caused it (nullable);
 * {@code detail} is the human-readable line. {@code ts} is epoch millis; {@code id} orders entries.
 */
public record FactionHistoryRow(long id, String faction, long ts, String type, String actor, String detail) {}
