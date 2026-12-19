package com.tricore.dungeon.instance;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;

/**
 * The lifecycle state machine for a single {@link DungeonInstance} ({@code dungeons-design.md} §4 / roadmap P3).
 * The happy path is {@code CREATING → WAITING → ACTIVE → BOSS → COMPLETED → CLEANING → DESTROYED}; a run can drop
 * to {@code FAILED} from any live state (wipe / timeout / abandon / creation error), and {@code FAILED → CLEANING
 * → DESTROYED} always runs so a slot is never left dirty. Transition legality is enforced centrally by
 * {@link #canTransitionTo(InstanceState)} so no code path can move an instance illegally (e.g. re-completing, or
 * skipping cleanup).
 */
public enum InstanceState {

    /** Slot acquired; rooms are being pasted. */
    CREATING,
    /** Rooms ready; waiting for the party to be teleported in / ready. */
    WAITING,
    /** The party is running the dungeon (non-boss rooms). */
    ACTIVE,
    /** The boss room is engaged. */
    BOSS,
    /** The boss is dead and the run succeeded — completion awards commit exactly here. */
    COMPLETED,
    /** The run ended without success (wipe / timeout / abandon / creation error). No completion awards. */
    FAILED,
    /** The slot is being air-filled / entities purged. */
    CLEANING,
    /** Terminal — the slot is empty and returned to the pool. */
    DESTROYED;

    private static final Map<InstanceState, EnumSet<InstanceState>> LEGAL = new EnumMap<>(InstanceState.class);

    static {
        LEGAL.put(CREATING, EnumSet.of(WAITING, FAILED, CLEANING));
        LEGAL.put(WAITING, EnumSet.of(ACTIVE, FAILED, CLEANING));
        LEGAL.put(ACTIVE, EnumSet.of(BOSS, FAILED, CLEANING));
        LEGAL.put(BOSS, EnumSet.of(COMPLETED, FAILED, CLEANING));
        LEGAL.put(COMPLETED, EnumSet.of(CLEANING));
        LEGAL.put(FAILED, EnumSet.of(CLEANING));
        LEGAL.put(CLEANING, EnumSet.of(DESTROYED));
        LEGAL.put(DESTROYED, EnumSet.noneOf(InstanceState.class));
    }

    /** True if a direct move from this state to {@code next} is a legal lifecycle transition. */
    public boolean canTransitionTo(InstanceState next) {
        return next != null && LEGAL.getOrDefault(this, EnumSet.noneOf(InstanceState.class)).contains(next);
    }

    /** True while the party is (or could be) inside: {@link #WAITING}, {@link #ACTIVE}, {@link #BOSS}. */
    public boolean isLive() {
        return this == WAITING || this == ACTIVE || this == BOSS;
    }

    /** True once the run's outcome is decided (success or failure) but before/through teardown. */
    public boolean isResolved() {
        return this == COMPLETED || this == FAILED || this == CLEANING || this == DESTROYED;
    }

    /** True only for {@link #DESTROYED} — nothing follows. */
    public boolean isTerminal() {
        return this == DESTROYED;
    }
}
