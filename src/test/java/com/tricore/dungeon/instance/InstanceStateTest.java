package com.tricore.dungeon.instance;

import org.junit.jupiter.api.Test;

import static com.tricore.dungeon.instance.InstanceState.ACTIVE;
import static com.tricore.dungeon.instance.InstanceState.BOSS;
import static com.tricore.dungeon.instance.InstanceState.CLEANING;
import static com.tricore.dungeon.instance.InstanceState.COMPLETED;
import static com.tricore.dungeon.instance.InstanceState.CREATING;
import static com.tricore.dungeon.instance.InstanceState.DESTROYED;
import static com.tricore.dungeon.instance.InstanceState.FAILED;
import static com.tricore.dungeon.instance.InstanceState.WAITING;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the instance lifecycle machine. The happy path must be legal end-to-end, the failure
 * branch must always be able to reach cleanup + teardown, and illegal jumps (re-complete, skip cleanup, resurrect
 * a destroyed slot) must be rejected — this is what prevents a slot ever being left dirty (roadmap P3 acceptance).
 */
class InstanceStateTest {

    @Test
    void happyPathIsLegalEndToEnd() {
        assertTrue(CREATING.canTransitionTo(WAITING));
        assertTrue(WAITING.canTransitionTo(ACTIVE));
        assertTrue(ACTIVE.canTransitionTo(BOSS));
        assertTrue(BOSS.canTransitionTo(COMPLETED));
        assertTrue(COMPLETED.canTransitionTo(CLEANING));
        assertTrue(CLEANING.canTransitionTo(DESTROYED));
    }

    @Test
    void everyLiveStateCanFail() {
        assertTrue(CREATING.canTransitionTo(FAILED));
        assertTrue(WAITING.canTransitionTo(FAILED));
        assertTrue(ACTIVE.canTransitionTo(FAILED));
        assertTrue(BOSS.canTransitionTo(FAILED));
    }

    @Test
    void failureAlwaysReachesTeardown() {
        assertTrue(FAILED.canTransitionTo(CLEANING));
        assertTrue(CLEANING.canTransitionTo(DESTROYED));
    }

    @Test
    void illegalTransitionsAreRejected() {
        assertFalse(CREATING.canTransitionTo(ACTIVE));   // no skipping WAITING
        assertFalse(ACTIVE.canTransitionTo(COMPLETED));  // completion only out of BOSS
        assertFalse(COMPLETED.canTransitionTo(COMPLETED)); // no re-completion
        assertFalse(COMPLETED.canTransitionTo(DESTROYED)); // must clean before destroy
        assertFalse(DESTROYED.canTransitionTo(CLEANING));  // terminal — nothing follows
        assertFalse(DESTROYED.canTransitionTo(CREATING));
        assertFalse(FAILED.canTransitionTo(COMPLETED));    // a failed run never completes
        assertFalse(ACTIVE.canTransitionTo(null));
    }

    @Test
    void statePredicates() {
        assertTrue(WAITING.isLive());
        assertTrue(ACTIVE.isLive());
        assertTrue(BOSS.isLive());
        assertFalse(CREATING.isLive());
        assertFalse(COMPLETED.isLive());
        assertTrue(COMPLETED.isResolved());
        assertTrue(FAILED.isResolved());
        assertFalse(ACTIVE.isResolved());
        assertTrue(DESTROYED.isTerminal());
        assertFalse(CLEANING.isTerminal());
    }
}
