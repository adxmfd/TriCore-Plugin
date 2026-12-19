package com.tricore.watchdog;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Per-player <em>sanctioned-ability</em> windows. While a player's window is open, the RPG layer's
 * server-dealt synthetic AoE / cleave / multi-target hits are exempt from the combat checks (consulted by
 * {@link WatchdogManager#handleAttack}). A window is opened by the ability dispatcher immediately before it
 * deals such damage.
 *
 * <p>Two safety properties are enforced here (and unit-tested): a window's duration is <b>clamped</b> to a
 * configurable maximum, so a caller bug can never turn it into a long anti-cheat bypass; and time comes from an
 * <b>injectable clock</b> (defaulting to {@link System#currentTimeMillis()}), so the open/expire/clamp
 * behaviour is deterministically testable without sleeping.
 *
 * <p>Thread-safe: opened from the RPG dispatcher and read from the combat-check path.
 */
public final class AbilityWindow {

    private final Map<UUID, Long> until = new ConcurrentHashMap<>();
    private final LongSupplier clock;
    private volatile long maxMillis;

    /** Production constructor: real wall-clock time. */
    public AbilityWindow(long maxMillis) {
        this(maxMillis, System::currentTimeMillis);
    }

    /** Test constructor: an injectable clock so expiry/clamp can be exercised deterministically. */
    AbilityWindow(long maxMillis, LongSupplier clock) {
        this.maxMillis = Math.max(0, maxMillis);
        this.clock = clock;
    }

    public void setMaxMillis(long maxMillis) {
        this.maxMillis = Math.max(0, maxMillis);
    }

    public long maxMillis() {
        return maxMillis;
    }

    /**
     * Opens a window for {@code id}, its duration clamped to {@code [0, maxMillis]}. If a window is already
     * open it is <b>replaced</b> — each call resets the expiry to {@code now + clampedDuration} (it does not
     * keep the longer of the two). The dispatcher opens a fresh short window before every synthetic burst, so
     * reset-on-reopen is the intended behaviour. A clamped duration of 0 opens nothing (a disabled/zero max, or
     * a non-positive request, is a no-op).
     */
    public void open(UUID id, long millis) {
        if (id == null) return;
        long ms = Math.max(0, Math.min(millis, maxMillis));
        if (ms == 0) return;
        until.put(id, clock.getAsLong() + ms);
    }

    /** True while a window is currently open for {@code id}. */
    public boolean isOpen(UUID id) {
        Long u = until.get(id);
        return u != null && clock.getAsLong() < u;
    }

    /** Closes any open window for {@code id} immediately (windows also expire on their own). */
    public void close(UUID id) {
        if (id != null) until.remove(id);
    }

    /** Drops all windows (e.g. on shutdown). */
    public void clear() {
        until.clear();
    }

    /** Number of tracked (not necessarily still-open) windows — for tests/introspection. */
    int tracked() {
        return until.size();
    }
}
