package com.tricore.watchdog;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks each player's <em>violation level</em> (VL) per anti-cheat check and decides what action a new
 * violation warrants. VL <b>decays over time</b> (lazily, on access) so an old, isolated blip never
 * accumulates into a punishment — a cheater has to trip a check repeatedly, faster than it decays, before
 * it escalates. This is the confidence accumulator at the heart of the Watchdog system.
 *
 * <p>Pure logic (no Bukkit types) so the decay curve and the escalation decision are unit-testable.
 * Accessed only from the main thread in practice, but the maps are concurrent as a defensive measure.
 */
public final class ViolationTracker {

    /** The escalating response to a violation, from least to most severe. */
    public enum Action { NONE, ALERT, KICK, BAN }

    /** One (player, check) accumulator: its current VL and when it was last touched (for decay). */
    private static final class Entry {
        double vl;
        long last;
    }

    /** uuid -> (check name -> accumulator). */
    private final Map<UUID, Map<String, Entry>> map = new ConcurrentHashMap<>();

    /** VL points removed per millisecond of elapsed time (0 disables decay). */
    private volatile double decayPerMilli;

    public ViolationTracker(double decayAmount, long everySeconds) {
        setDecay(decayAmount, everySeconds);
    }

    /** Reconfigures the decay rate ("remove {@code amount} VL every {@code everySeconds} seconds"). */
    public void setDecay(double amount, long everySeconds) {
        this.decayPerMilli = everySeconds <= 0 ? 0.0 : Math.max(0.0, amount) / (everySeconds * 1000.0);
    }

    /**
     * Applies decay, then adds {@code amount} to the player's VL for {@code check}, and returns the new VL.
     */
    public double add(UUID id, String check, double amount, long now) {
        Entry e = map.computeIfAbsent(id, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(check, k -> new Entry());
        decay(e, now);
        e.vl += amount;
        e.last = now;
        return e.vl;
    }

    /** Returns the current (time-decayed) VL for a check without mutating it. */
    public double peek(UUID id, String check, long now) {
        Map<String, Entry> m = map.get(id);
        if (m == null) return 0.0;
        Entry e = m.get(check);
        if (e == null) return 0.0;
        long dt = now - e.last;
        double vl = (dt > 0 && decayPerMilli > 0.0) ? e.vl - decayPerMilli * dt : e.vl;
        return Math.max(0.0, vl);
    }

    private void decay(Entry e, long now) {
        long dt = now - e.last;
        // Only ever decay forward in time (guards against clock skew / out-of-order timestamps).
        if (dt > 0 && decayPerMilli > 0.0) {
            e.vl = Math.max(0.0, e.vl - decayPerMilli * dt);
        }
    }

    /** Clears one check's VL (e.g. after a punishment lands). */
    public void reset(UUID id, String check) {
        Map<String, Entry> m = map.get(id);
        if (m != null) m.remove(check);
    }

    /** Drops all of a player's tracked violations (call on quit). */
    public void clear(UUID id) {
        map.remove(id);
    }

    /**
     * Chooses the most severe action a {@code vl} warrants. A threshold of {@code 0} disables that tier;
     * a ban is only ever returned when {@code autoBan} is on (the master safety switch).
     */
    public static Action decide(double vl, int alertVl, int kickVl, int banVl, boolean autoBan) {
        if (autoBan && banVl > 0 && vl >= banVl) return Action.BAN;
        if (kickVl > 0 && vl >= kickVl) return Action.KICK;
        if (alertVl > 0 && vl >= alertVl) return Action.ALERT;
        return Action.NONE;
    }
}
