package com.tricore.rpg.ability;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Server-authoritative per-player ability cooldowns ({@code (player, abilityId) → expiry-millis}). The server
 * is the sole arbiter of fire rate: every use goes through {@link #tryUse}, so click-spam or a modified client
 * cannot exceed an ability's interval — excess presses simply no-op. This is what makes the flagship shortbow's
 * instant-fire anti-cheat-<b>safe</b> (canon items.md §A: "gated only by {@code AbilityCooldownService}").
 *
 * <p>Time comes from an injectable clock (defaulting to {@link System#currentTimeMillis()}) so enforcement is
 * deterministically unit-testable without sleeping. Thread-safe via a {@link ConcurrentHashMap}, though in
 * practice everything runs on the main thread.
 */
public final class AbilityCooldownService {

    private record Key(UUID player, String ability) {}

    private final Map<Key, Long> expiry = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    public AbilityCooldownService() {
        this(System::currentTimeMillis);
    }

    /** Test constructor: an injectable clock so cooldown enforcement can be exercised deterministically. */
    AbilityCooldownService(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * If the ability is off cooldown, starts a fresh {@code cooldownMillis} cooldown and returns {@code true}
     * (the caller may fire). If it is still cooling down, returns {@code false} and changes nothing. A
     * non-positive cooldown always succeeds and stores nothing (an uncapped ability).
     */
    public boolean tryUse(UUID player, String ability, long cooldownMillis) {
        if (player == null || ability == null) return false;
        long now = clock.getAsLong();
        Key key = new Key(player, ability);
        if (cooldownMillis <= 0) {
            expiry.remove(key);
            return true;
        }
        Long exp = expiry.get(key);
        if (exp != null && now < exp) return false;
        expiry.put(key, now + cooldownMillis);
        return true;
    }

    /**
     * Cuts {@code millis} off the ability's remaining cooldown for {@code player} (never below "ready"). Used by
     * tier improvements that refund cooldown (e.g. Sunder Masterwork's execute refund). No-op if not cooling down.
     */
    public void reduce(UUID player, String ability, long millis) {
        if (player == null || ability == null || millis <= 0) return;
        Key key = new Key(player, ability);
        Long exp = expiry.get(key);
        if (exp == null) return;
        long newExp = exp - millis;
        if (newExp <= clock.getAsLong()) expiry.remove(key); else expiry.put(key, newExp);
    }

    /** True while the ability is on cooldown for the player. */
    public boolean isCoolingDown(UUID player, String ability) {
        Long exp = expiry.get(new Key(player, ability));
        return exp != null && clock.getAsLong() < exp;
    }

    /** Milliseconds remaining on the ability's cooldown (0 if ready). */
    public long remainingMillis(UUID player, String ability) {
        Long exp = expiry.get(new Key(player, ability));
        if (exp == null) return 0;
        long left = exp - clock.getAsLong();
        return Math.max(0, left);
    }

    /** Drops all cooldowns for a player. */
    public void clear(UUID player) {
        if (player != null) expiry.keySet().removeIf(k -> k.player().equals(player));
    }

    /**
     * Drops only the player's EXPIRED (already-ready) cooldowns — the correct call on quit (R8). Active cooldowns are
     * kept so relogging cannot refund an ability's remaining cooldown (an exploit), while ready entries are still
     * reclaimed so the map does not accumulate stale per-player state.
     */
    public void clearExpired(UUID player) {
        if (player == null) return;
        long now = clock.getAsLong();
        expiry.entrySet().removeIf(e -> e.getKey().player().equals(player) && e.getValue() <= now);
    }

    /** Drops every cooldown (e.g. on disable). */
    public void clearAll() {
        expiry.clear();
    }

    /** Number of tracked (not necessarily still-active) cooldown entries — for tests/introspection. */
    int tracked() {
        return expiry.size();
    }
}
