package com.tricore.storage;

/**
 * One row of the security {@code audit_log}: a timestamped security-relevant event.
 *
 * @param ts     epoch millis the event occurred
 * @param actor  who caused it (player name, "console", or a Discord user), may be null
 * @param ip     the connecting IP involved, may be null/blank
 * @param action a short action key, e.g. {@code login-success}, {@code lockout}, {@code unregister}
 * @param target the account/player the action was about, may be null
 * @param detail free-text extra context, may be null
 */
public record AuditEntry(long ts, String actor, String ip, String action, String target, String detail) {}
