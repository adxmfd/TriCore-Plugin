package com.tricore.storage;

/**
 * Outcome of recording a failed login against the persisted {@code login_attempts} throttle.
 *
 * @param locked      true if this failure tripped (or renewed) a lockout for the account+IP
 * @param lockedUntil epoch millis the lockout expires (only meaningful when {@link #locked} is true)
 * @param remaining   attempts left before the next lockout (0 when {@link #locked})
 */
public record LoginThrottle(boolean locked, long lockedUntil, int remaining) {}
