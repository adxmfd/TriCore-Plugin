package com.tricore.storage;

/** A persisted faction relation: {@code faction} sees {@code other} as {@code relation} (ALLY/ENEMY). */
public record RelationRow(String faction, String other, String relation) {}
