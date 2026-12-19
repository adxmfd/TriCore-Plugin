package com.tricore.storage;

/** A persisted faction row (identity model). {@code leader} is the leader's UUID string, or null. */
public record FactionRow(String name, String tag, String color, String leader, long created,
                         boolean bold, boolean italic) {}
