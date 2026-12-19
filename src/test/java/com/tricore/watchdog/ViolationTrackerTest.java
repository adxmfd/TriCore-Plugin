package com.tricore.watchdog;

import com.tricore.watchdog.ViolationTracker.Action;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ViolationTrackerTest {

    @Test
    void vlDecaysOverTime() {
        ViolationTracker t = new ViolationTracker(1.0, 20); // 1 VL removed per 20s = 0.05/s
        UUID id = UUID.randomUUID();
        assertEquals(5.0, t.add(id, "reach", 5.0, 0L), 1e-9);
        // 20s later, one point has decayed away.
        assertEquals(4.0, t.peek(id, "reach", 20_000L), 1e-9);
        // Decay never goes below zero.
        assertEquals(0.0, t.peek(id, "reach", 10_000_000L), 1e-9);
    }

    @Test
    void addAppliesDecayBeforeIncrementing() {
        ViolationTracker t = new ViolationTracker(1.0, 20);
        UUID id = UUID.randomUUID();
        t.add(id, "speed", 5.0, 0L);
        // At 20s the stored 5 has decayed to 4; adding 1 lands at 5, not 6.
        assertEquals(5.0, t.add(id, "speed", 1.0, 20_000L), 1e-9);
    }

    @Test
    void resetAndClearDropViolations() {
        ViolationTracker t = new ViolationTracker(0.0, 0); // no decay
        UUID id = UUID.randomUUID();
        t.add(id, "fly", 3.0, 0L);
        t.reset(id, "fly");
        assertEquals(0.0, t.peek(id, "fly", 0L), 1e-9);
        t.add(id, "nuker", 2.0, 0L);
        t.clear(id);
        assertEquals(0.0, t.peek(id, "nuker", 0L), 1e-9);
    }

    @Test
    void decidePicksMostSevereReachedTier() {
        assertEquals(Action.NONE, ViolationTracker.decide(3, 4, 12, 30, false));
        assertEquals(Action.ALERT, ViolationTracker.decide(4, 4, 12, 30, false));
        assertEquals(Action.KICK, ViolationTracker.decide(12, 4, 12, 30, false));
        // Auto-ban off: even at/above ban-vl we only kick.
        assertEquals(Action.KICK, ViolationTracker.decide(30, 4, 12, 30, false));
        // Auto-ban on: ban-vl now bans.
        assertEquals(Action.BAN, ViolationTracker.decide(30, 4, 12, 30, true));
    }

    @Test
    void zeroThresholdDisablesThatTier() {
        // kick-vl 0 => a check that only alerts, never kicks, no matter how high the VL climbs.
        assertEquals(Action.ALERT, ViolationTracker.decide(999, 4, 0, 0, false));
        // alert-vl 0 => no alert; below (disabled) kick it stays NONE.
        assertEquals(Action.NONE, ViolationTracker.decide(5, 0, 12, 30, false));
        // ban disabled (ban-vl 0) even with auto-ban on falls back to kick.
        assertEquals(Action.KICK, ViolationTracker.decide(999, 4, 12, 0, true));
    }
}
