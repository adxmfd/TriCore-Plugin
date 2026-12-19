package com.tricore.web;

import com.tricore.auth.PasswordHasher;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Credential + session management for the web dashboard. The password is only ever compared as a
 * PBKDF2 hash (via {@link PasswordHasher}); no plaintext is stored. A successful login mints a random
 * session token (delivered as an {@code HttpOnly} cookie) plus a per-session CSRF token that the page
 * echoes back in a header on every state-changing request. Failed logins are rate-limited per IP.
 */
final class WebAuth {

    private static final SecureRandom RANDOM = new SecureRandom();

    /** A live login session. {@code csrf} guards POSTs; {@code expires} slides forward on each use. */
    static final class Session {
        final String csrf;
        volatile long expires;

        Session(String csrf, long expires) {
            this.csrf = csrf;
            this.expires = expires;
        }
    }

    private static final class Attempt {
        int count;
        long lockedUntil;
    }

    private volatile String username = "";
    private volatile String passwordHash = "";
    private volatile long sessionMillis = 120 * 60_000L;

    private final int maxAttempts;
    private final long lockoutMillis;

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();

    WebAuth(int maxAttempts, long lockoutMillis) {
        this.maxAttempts = maxAttempts;
        this.lockoutMillis = lockoutMillis;
    }

    void configure(String username, String passwordHash, long sessionMillis) {
        String newUser = username == null ? "" : username;
        String newHash = passwordHash == null ? "" : passwordHash;
        // Any credential change revokes every live session — so rotating the password (or user) actually
        // locks out a stolen/renewed session cookie, not just future logins.
        boolean credsChanged = !this.username.equals(newUser) || !this.passwordHash.equals(newHash);
        this.username = newUser;
        this.passwordHash = newHash;
        this.sessionMillis = Math.max(60_000L, sessionMillis);
        if (credsChanged) invalidateAll();
    }

    boolean configured() {
        return !username.isBlank() && !passwordHash.isBlank();
    }

    boolean lockedOut(String ip) {
        Attempt a = attempts.get(ip);
        return a != null && a.lockedUntil > now();
    }

    /** @return a new session token on success, or null on bad credentials / while locked out. */
    String login(String user, String pass, String ip) {
        if (lockedOut(ip)) return null;
        // Use non-short-circuit '&' so PBKDF2 verify ALWAYS runs regardless of whether the username
        // matched — otherwise a wrong username would return early and leak (via timing) that the
        // username was wrong before the expensive hash ran.
        boolean userOk = configured() && constantTimeEquals(user, username);
        boolean passOk = PasswordHasher.verify(pass == null ? "" : pass, passwordHash);
        if (!(userOk & passOk)) {
            recordFailure(ip);
            return null;
        }
        attempts.remove(ip);
        String token = randomToken();
        sessions.put(token, new Session(randomToken(), now() + sessionMillis));
        return token;
    }

    /** @return the (renewed) session for a token, or null if unknown/expired. */
    Session validate(String token) {
        if (token == null) return null;
        Session s = sessions.get(token);
        if (s == null) return null;
        long t = now();
        if (s.expires < t) {
            sessions.remove(token);
            return null;
        }
        s.expires = t + sessionMillis; // sliding expiry
        return s;
    }

    void logout(String token) {
        if (token != null) sessions.remove(token);
    }

    /** Drops every live session (called when the password is rotated / dashboard reconfigured). */
    void invalidateAll() {
        sessions.clear();
    }

    private void recordFailure(String ip) {
        attempts.compute(ip, (k, a) -> {
            Attempt cur = a == null ? new Attempt() : a;
            if (cur.lockedUntil > now()) return cur; // already locked; don't extend on each try
            cur.count++;
            if (maxAttempts > 0 && cur.count >= maxAttempts) {
                cur.lockedUntil = now() + lockoutMillis;
                cur.count = 0;
            }
            return cur;
        });
    }

    private static String randomToken() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        byte[] x = a.getBytes(StandardCharsets.UTF_8);
        byte[] y = b.getBytes(StandardCharsets.UTF_8);
        if (x.length != y.length) return false;
        int diff = 0;
        for (int i = 0; i < x.length; i++) diff |= x[i] ^ y[i];
        return diff == 0;
    }

    private static long now() {
        return System.currentTimeMillis();
    }
}
