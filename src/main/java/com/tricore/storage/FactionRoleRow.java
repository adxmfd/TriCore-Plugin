package com.tricore.storage;

/** A persisted custom faction role: {@code perms} is the {@link com.tricore.faction.Perm} bitmask. */
public record FactionRoleRow(String faction, String name, int rank, int perms) {}
