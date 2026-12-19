package com.tricore.monument.challenge;

/**
 * The lifecycle state of one relic's acquisition, as shown in {@code /monument} and the admin tools.
 * Derived from prerequisites + persisted challenge progress + Monument activation state.
 */
public enum ChallengeStatus {

    /** Prerequisites not yet met — the challenge can't be worked on. */
    LOCKED,

    /** Available and being tracked, objective not yet met. */
    IN_PROGRESS,

    /** Objective met and the physical relic awarded, but not yet carried back and inserted. */
    COMPLETE,

    /** The relic has been inserted into the Monument — its Blessing is live. */
    ACTIVATED,

    /** The mysterious final relic while still concealed (before 11/12). */
    HIDDEN
}
