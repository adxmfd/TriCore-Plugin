package com.tricore.storage;

/**
 * Per-account IP-login preferences. {@code rememberIp} is the player's opt-in toggle (default true):
 * when on, connecting from a remembered IP auto-authenticates. {@code ipInitialized} is a one-shot flag
 * set once the account's first IP has been auto-remembered (or the player has manually managed their IPs),
 * so clearing the IP list does NOT re-trigger the first-login auto-save.
 */
public record LoginPrefs(boolean rememberIp, boolean ipInitialized) {
    public static final LoginPrefs DEFAULT = new LoginPrefs(true, false);
}
