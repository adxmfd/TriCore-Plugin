package com.tricore.watchdog;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the Watchdog sanctioned-ability window (Phase-0 seam). Uses the injectable-clock constructor
 * so open/expire/clamp behaviour is exercised deterministically, with no sleeping and no Bukkit.
 */
class AbilityWindowTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);

    private AbilityWindow window(long maxMillis) {
        return new AbilityWindow(maxMillis, now::get);
    }

    @Test
    void notOpenBeforeAnythingIsOpened() {
        AbilityWindow w = window(1500);
        assertFalse(w.isOpen(UUID.randomUUID()));
    }

    @Test
    void openThenOpen_untilItExpires() {
        AbilityWindow w = window(1500);
        UUID id = UUID.randomUUID();
        w.open(id, 500);
        assertTrue(w.isOpen(id), "open immediately after opening");
        now.addAndGet(499);
        assertTrue(w.isOpen(id), "still open 1ms before expiry");
        now.addAndGet(1);            // now exactly at the expiry instant
        assertFalse(w.isOpen(id), "closed at the expiry instant (now < until is false)");
    }

    @Test
    void durationIsClampedToMax() {
        AbilityWindow w = window(1500);
        UUID id = UUID.randomUUID();
        w.open(id, 10_000_000L);     // absurd request must be clamped to the 1500ms ceiling
        now.addAndGet(1499);
        assertTrue(w.isOpen(id), "still open at max-1ms");
        now.addAndGet(1);
        assertFalse(w.isOpen(id), "closed at max — the clamp prevents a long bypass");
    }

    @Test
    void zeroOrNegativeDurationOpensNothing() {
        AbilityWindow w = window(1500);
        UUID id = UUID.randomUUID();
        w.open(id, 0);
        assertFalse(w.isOpen(id));
        w.open(id, -50);
        assertFalse(w.isOpen(id));
        assertEquals(0, w.tracked(), "no entry is stored for a no-op open");
    }

    @Test
    void maxZeroDisablesTheWindowEntirely() {
        AbilityWindow w = window(0);
        UUID id = UUID.randomUUID();
        w.open(id, 500);
        assertFalse(w.isOpen(id), "a zero max means the window can never open");
    }

    @Test
    void closeClosesImmediately() {
        AbilityWindow w = window(1500);
        UUID id = UUID.randomUUID();
        w.open(id, 1000);
        assertTrue(w.isOpen(id));
        w.close(id);
        assertFalse(w.isOpen(id));
    }

    @Test
    void windowsAreIsolatedPerPlayer() {
        AbilityWindow w = window(1500);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        w.open(a, 500);
        assertTrue(w.isOpen(a));
        assertFalse(w.isOpen(b), "opening A must not open B");
    }

    @Test
    void reopeningExtendsTheWindow() {
        AbilityWindow w = window(1500);
        UUID id = UUID.randomUUID();
        w.open(id, 300);
        now.addAndGet(200);          // 100ms remaining on the first window
        w.open(id, 1000);            // extend
        now.addAndGet(150);          // past the original 300ms expiry...
        assertTrue(w.isOpen(id), "the re-open extended the window past the original expiry");
    }

    @Test
    void reopeningWithAShorterDurationResetsRatherThanKeepsTheLongerWindow() {
        AbilityWindow w = window(1500);
        UUID id = UUID.randomUUID();
        w.open(id, 1000);            // original: would last to now+1000
        now.addAndGet(100);
        w.open(id, 200);             // RESET to now+200 (shorter) — not "keep the longer 1000ms"
        now.addAndGet(150);          // +250 total: within the reset 200ms window (expires at +300)
        assertTrue(w.isOpen(id));
        now.addAndGet(100);          // +350 total: past the reset window, though the original 1000ms would still be open
        assertFalse(w.isOpen(id), "re-open replaces the window; it does not retain the longer original");
    }

    @Test
    void clearRemovesAllWindows() {
        AbilityWindow w = window(1500);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        w.open(a, 1000);
        w.open(b, 1000);
        w.clear();
        assertFalse(w.isOpen(a));
        assertFalse(w.isOpen(b));
        assertEquals(0, w.tracked());
    }

    @Test
    void setMaxMillisTakesEffectForSubsequentOpens() {
        AbilityWindow w = window(1500);
        w.setMaxMillis(100);
        UUID id = UUID.randomUUID();
        w.open(id, 500);             // clamped to the new 100ms max
        now.addAndGet(99);
        assertTrue(w.isOpen(id));
        now.addAndGet(1);
        assertFalse(w.isOpen(id));
    }
}
