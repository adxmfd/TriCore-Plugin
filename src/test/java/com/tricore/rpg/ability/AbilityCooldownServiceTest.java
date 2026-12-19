package com.tricore.rpg.ability;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the server-authoritative {@link AbilityCooldownService}. Uses the injectable-clock constructor
 * so fire-rate enforcement (the anti-cheat-relevant property) is exercised deterministically without sleeping.
 */
class AbilityCooldownServiceTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);

    private AbilityCooldownService service() {
        return new AbilityCooldownService(now::get);
    }

    @Test
    void firstUseSucceedsThenBlocksUntilExpiry() {
        AbilityCooldownService s = service();
        UUID id = UUID.randomUUID();
        assertTrue(s.tryUse(id, "shortbow_fire", 750), "first use fires");
        assertFalse(s.tryUse(id, "shortbow_fire", 750), "immediate re-use is blocked");
        now.addAndGet(749);
        assertFalse(s.tryUse(id, "shortbow_fire", 750), "still blocked 1ms before expiry");
        now.addAndGet(1);
        assertTrue(s.tryUse(id, "shortbow_fire", 750), "fires again exactly at expiry");
    }

    @Test
    void clickSpamCannotExceedTheInterval() {
        AbilityCooldownService s = service();
        UUID id = UUID.randomUUID();
        int fired = 0;
        // 100 rapid presses within a single 750ms window — only the first may fire.
        for (int i = 0; i < 100; i++) {
            if (s.tryUse(id, "shortbow_fire", 750)) fired++;
        }
        assertEquals(1, fired, "server-authoritative cooldown: spam yields exactly one shot per window");
    }

    @Test
    void zeroCooldownAlwaysFiresAndStoresNothing() {
        AbilityCooldownService s = service();
        UUID id = UUID.randomUUID();
        assertTrue(s.tryUse(id, "x", 0));
        assertTrue(s.tryUse(id, "x", 0));
        assertEquals(0, s.tracked(), "an uncapped ability stores no cooldown entry");
    }

    @Test
    void cooldownsAreIsolatedPerPlayerAndAbility() {
        AbilityCooldownService s = service();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertTrue(s.tryUse(a, "fire", 750));
        assertTrue(s.tryUse(b, "fire", 750), "player B is not affected by player A's cooldown");
        assertTrue(s.tryUse(a, "slam", 750), "a different ability has its own cooldown");
        assertFalse(s.tryUse(a, "fire", 750), "same player + ability is still blocked");
    }

    @Test
    void remainingAndIsCoolingDownReflectTheClock() {
        AbilityCooldownService s = service();
        UUID id = UUID.randomUUID();
        s.tryUse(id, "slam", 12_000);
        assertTrue(s.isCoolingDown(id, "slam"));
        assertEquals(12_000, s.remainingMillis(id, "slam"));
        now.addAndGet(5_000);
        assertEquals(7_000, s.remainingMillis(id, "slam"));
        now.addAndGet(7_000);
        assertFalse(s.isCoolingDown(id, "slam"));
        assertEquals(0, s.remainingMillis(id, "slam"));
    }

    @Test
    void clearRemovesOnlyThatPlayersCooldowns() {
        AbilityCooldownService s = service();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        s.tryUse(a, "fire", 750);
        s.tryUse(b, "fire", 750);
        s.clear(a);
        assertTrue(s.tryUse(a, "fire", 750), "A's cooldown was cleared");
        assertFalse(s.tryUse(b, "fire", 750), "B's cooldown is untouched");
    }

    @Test
    void clearExpiredKeepsActiveCooldownsSoRelogCannotRefund() {
        // R8 exploit fix: on quit only READY cooldowns are freed; an ability still cooling down survives a relog.
        AbilityCooldownService s = service();
        UUID id = UUID.randomUUID();
        s.tryUse(id, "ready_soon", 750);      // will be expired by quit time
        s.tryUse(id, "long_slam", 40_000);    // still active at quit time
        now.addAndGet(1_000);                 // 1s later: ready_soon expired, long_slam still cooling
        s.clearExpired(id);                   // simulate PlayerQuit
        assertEquals(1, s.tracked(), "only the still-active cooldown is retained after quit");
        assertFalse(s.isCoolingDown(id, "ready_soon"), "an already-ready cooldown is reclaimed on quit");
        assertTrue(s.isCoolingDown(id, "long_slam"), "an active cooldown survives quit — no relog refund");
    }

    @Test
    void clearExpiredLeavesOnlyTheStillActiveEntry() {
        AbilityCooldownService s = service();
        UUID id = UUID.randomUUID();
        s.tryUse(id, "a", 500);
        s.tryUse(id, "b", 500);
        now.addAndGet(500);                   // both expired
        s.clearExpired(id);
        assertEquals(0, s.tracked(), "all ready cooldowns reclaimed when none are active");
    }
}
