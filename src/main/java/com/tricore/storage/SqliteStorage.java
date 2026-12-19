package com.tricore.storage;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * SQLite {@link Storage} implementation. A single connection is held open for the plugin lifetime and
 * every access is {@code synchronized}, so it is safe to call from async tasks. The sqlite-jdbc driver
 * is supplied at runtime by Paper via the {@code libraries:} block in plugin.yml.
 *
 * <p>Owns a single-thread executor ({@link #execute(Runnable)}) for off-main DB work; {@link #close()}
 * drains it before closing the connection so queued writes can't run against a closed connection.
 */
public final class SqliteStorage implements Storage {

    private final File file;
    private final Logger logger;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TriCore-Storage");
        t.setDaemon(true);
        return t;
    });
    private Connection connection;

    public SqliteStorage(File dataFolder, Logger logger) {
        this.file = new File(dataFolder, "tricore.db");
        this.logger = logger;
    }

    @Override
    public void execute(Runnable task) {
        try {
            executor.execute(task);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // executor already shutting down — run inline as a last resort so nothing is silently lost
            task.run();
        }
    }

    public synchronized void connect() throws SQLException {
        if (connection != null && !connection.isClosed()) return;
        //noinspection ResultOfMethodCallIgnored
        file.getParentFile().mkdirs();
        // Forward slashes work on every OS; backslashes in a Windows path confuse the JDBC URL.
        String url = "jdbc:sqlite:" + file.getAbsolutePath().replace('\\', '/');
        connection = DriverManager.getConnection(url);
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA foreign_keys = ON");
            st.execute("PRAGMA journal_mode = WAL");
        }
        createSchema();
    }

    private void createSchema() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("""
                CREATE TABLE IF NOT EXISTS accounts (
                    uuid            TEXT PRIMARY KEY,
                    name            TEXT NOT NULL,
                    password        TEXT NOT NULL,
                    discord_id      TEXT,
                    auto_login      INTEGER NOT NULL DEFAULT 0,
                    registration_ip TEXT,
                    last_ip         TEXT,
                    last_login      INTEGER NOT NULL DEFAULT 0
                )""");
            st.execute("CREATE INDEX IF NOT EXISTS idx_accounts_name ON accounts(name COLLATE NOCASE)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_accounts_discord ON accounts(discord_id)");
            st.execute("""
                CREATE TABLE IF NOT EXISTS homes (
                    uuid   TEXT NOT NULL,
                    name   TEXT NOT NULL,
                    world  TEXT NOT NULL,
                    x      REAL NOT NULL,
                    y      REAL NOT NULL,
                    z      REAL NOT NULL,
                    yaw    REAL NOT NULL,
                    pitch  REAL NOT NULL,
                    PRIMARY KEY (uuid, name COLLATE NOCASE)
                )""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS chat_prefs (
                    uuid  TEXT PRIMARY KEY,
                    tag   TEXT,
                    color TEXT
                )""");
            // Server-wide warps (global, not per-player). Name is the case-insensitive primary key.
            st.execute("""
                CREATE TABLE IF NOT EXISTS warps (
                    name       TEXT PRIMARY KEY COLLATE NOCASE,
                    world      TEXT NOT NULL,
                    x          REAL NOT NULL,
                    y          REAL NOT NULL,
                    z          REAL NOT NULL,
                    yaw        REAL NOT NULL,
                    pitch      REAL NOT NULL,
                    created_by TEXT,
                    restricted INTEGER NOT NULL DEFAULT 0
                )""");
            // Persisted login throttle, keyed by account + connecting IP so a lockout survives a
            // reconnect (an in-memory counter reset on quit was the main brute-force hole). No FK to
            // accounts: with auth disabled players own homes/prefs without an account row, so child
            // tables stay account-independent; account deletion is cleaned up explicitly instead.
            st.execute("""
                CREATE TABLE IF NOT EXISTS login_attempts (
                    uuid          TEXT NOT NULL,
                    ip            TEXT NOT NULL,
                    fail_count    INTEGER NOT NULL DEFAULT 0,
                    window_start  INTEGER NOT NULL DEFAULT 0,
                    locked_until  INTEGER NOT NULL DEFAULT 0,
                    lockout_count INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (uuid, ip)
                )""");
            // Managed sessions: a returning player from a non-revoked, unexpired (uuid, ip) session skips
            // the login prompt. Revocable (logout / password change / unregister / admin), unlike the old
            // bare last-ip check — which couldn't be invalidated when a password was rotated.
            st.execute("""
                CREATE TABLE IF NOT EXISTS sessions (
                    uuid    TEXT NOT NULL,
                    ip      TEXT NOT NULL,
                    created INTEGER NOT NULL,
                    expires INTEGER NOT NULL,
                    revoked INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (uuid, ip)
                )""");
            // Security audit trail. Deliberately NOT cascaded on account deletion — kept for forensics.
            st.execute("""
                CREATE TABLE IF NOT EXISTS audit_log (
                    id     INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts     INTEGER NOT NULL,
                    actor  TEXT,
                    ip     TEXT,
                    action TEXT NOT NULL,
                    target TEXT,
                    detail TEXT
                )""");
            st.execute("CREATE INDEX IF NOT EXISTS idx_audit_target ON audit_log(target COLLATE NOCASE)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_audit_ts ON audit_log(ts)");
            // Factions (identity + relations). name is the case-insensitive identity.
            st.execute("""
                CREATE TABLE IF NOT EXISTS factions (
                    name    TEXT PRIMARY KEY COLLATE NOCASE,
                    tag     TEXT NOT NULL,
                    color   TEXT,
                    leader  TEXT,
                    created INTEGER NOT NULL DEFAULT 0,
                    bold    INTEGER NOT NULL DEFAULT 0,
                    italic  INTEGER NOT NULL DEFAULT 0
                )""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_members (
                    uuid    TEXT PRIMARY KEY,
                    faction TEXT NOT NULL COLLATE NOCASE,
                    role    TEXT
                )""");
            st.execute("CREATE INDEX IF NOT EXISTS idx_faction_members ON faction_members(faction COLLATE NOCASE)");
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_relations (
                    faction  TEXT NOT NULL COLLATE NOCASE,
                    other    TEXT NOT NULL COLLATE NOCASE,
                    relation TEXT NOT NULL,
                    PRIMARY KEY (faction, other)
                )""");
            // Custom faction roles (RBAC). Member/Leader are implicit and never stored here.
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_roles (
                    faction TEXT NOT NULL COLLATE NOCASE,
                    name    TEXT NOT NULL COLLATE NOCASE,
                    rank    INTEGER NOT NULL DEFAULT 0,
                    perms   INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (faction, name)
                )""");
            // One shared ender chest per faction; data is a base64-encoded ItemStack blob.
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_echest (
                    faction TEXT PRIMARY KEY COLLATE NOCASE,
                    data    TEXT,
                    updated INTEGER NOT NULL DEFAULT 0
                )""");
            // Faction history log (wars, relations, admin actions, …).
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_history (
                    id      INTEGER PRIMARY KEY AUTOINCREMENT,
                    faction TEXT NOT NULL COLLATE NOCASE,
                    ts      INTEGER NOT NULL,
                    type    TEXT NOT NULL,
                    actor   TEXT,
                    detail  TEXT
                )""");
            st.execute("CREATE INDEX IF NOT EXISTS idx_faction_history ON faction_history(faction COLLATE NOCASE, id)");
            // Active/prep faction wars (a scored event overlay — never changes block/PvP protection).
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_wars (
                    faction_a    TEXT NOT NULL COLLATE NOCASE,
                    faction_b    TEXT NOT NULL COLLATE NOCASE,
                    state        TEXT NOT NULL,
                    objective    TEXT NOT NULL,
                    prep_until   INTEGER NOT NULL DEFAULT 0,
                    active_until INTEGER NOT NULL DEFAULT 0,
                    score_a      INTEGER NOT NULL DEFAULT 0,
                    score_b      INTEGER NOT NULL DEFAULT 0,
                    target_score INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (faction_a, faction_b)
                )""");
            // Per-account trusted IPs (P2-6): a login from an IP not listed here forces Discord 2FA.
            st.execute("""
                CREATE TABLE IF NOT EXISTS trusted_ips (
                    uuid  TEXT NOT NULL,
                    ip    TEXT NOT NULL,
                    added INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (uuid, ip)
                )""");
            // IP-based auto-login: remembered IPs authenticate the player automatically on join.
            st.execute("""
                CREATE TABLE IF NOT EXISTS login_ips (
                    uuid  TEXT NOT NULL,
                    ip    TEXT NOT NULL,
                    added INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (uuid, ip)
                )""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS login_prefs (
                    uuid          TEXT PRIMARY KEY,
                    remember_ip   INTEGER NOT NULL DEFAULT 1,
                    ip_remembered INTEGER NOT NULL DEFAULT 0
                )""");
        }
        migrate();
    }

    /** Additive migrations for databases created by an earlier TriCore version. */
    private void migrate() throws SQLException {
        if (!columnExists("accounts", "discord_id")) {
            try (Statement st = connection.createStatement()) {
                st.execute("ALTER TABLE accounts ADD COLUMN discord_id TEXT");
                st.execute("CREATE INDEX IF NOT EXISTS idx_accounts_discord ON accounts(discord_id)");
            }
        }
        if (!columnExists("accounts", "auto_login")) {
            try (Statement st = connection.createStatement()) {
                st.execute("ALTER TABLE accounts ADD COLUMN auto_login INTEGER NOT NULL DEFAULT 0");
            }
        }
        // login_attempts.lockout_count was added for escalating-backoff lockouts.
        if (columnExists("login_attempts", "uuid") && !columnExists("login_attempts", "lockout_count")) {
            try (Statement st = connection.createStatement()) {
                st.execute("ALTER TABLE login_attempts ADD COLUMN lockout_count INTEGER NOT NULL DEFAULT 0");
            }
        }
        // Faction tag styling + per-member role (faction_roles is created by createSchema's IF NOT EXISTS).
        if (columnExists("factions", "name") && !columnExists("factions", "bold")) {
            try (Statement st = connection.createStatement()) {
                st.execute("ALTER TABLE factions ADD COLUMN bold INTEGER NOT NULL DEFAULT 0");
                st.execute("ALTER TABLE factions ADD COLUMN italic INTEGER NOT NULL DEFAULT 0");
            }
        }
        if (columnExists("faction_members", "uuid") && !columnExists("faction_members", "role")) {
            try (Statement st = connection.createStatement()) {
                st.execute("ALTER TABLE faction_members ADD COLUMN role TEXT");
            }
        }
    }

    private boolean columnExists(String table, String column) throws SQLException {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) {
                if (column.equalsIgnoreCase(rs.getString("name"))) return true;
            }
        }
        return false;
    }

    public void close() {
        // Drain queued DB work first (NOT holding the monitor — tasks synchronize on `this`), so nothing
        // runs against a closed connection.
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) executor.shutdownNow();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
        synchronized (this) {
            if (connection == null) return;
            try {
                connection.close();
            } catch (SQLException e) {
                logger.warning("Failed to close database: " + e.getMessage());
            } finally {
                connection = null;
            }
        }
    }

    // ---------------------------------------------------------------- accounts

    public synchronized Account loadAccount(UUID uuid) {
        String sql = "SELECT name, password, discord_id, auto_login, registration_ip, last_ip, last_login "
                + "FROM accounts WHERE uuid = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new Account(uuid, rs.getString("name"), rs.getString("password"),
                        rs.getString("discord_id"), rs.getInt("auto_login") != 0,
                        rs.getString("registration_ip"), rs.getString("last_ip"), rs.getLong("last_login"));
            }
        } catch (SQLException e) {
            logger.severe("loadAccount(" + uuid + ") failed: " + e.getMessage());
            return null;
        }
    }

    /** @return the UUID of the account linked to {@code discordId}, or null if none is linked. */
    public synchronized UUID lookupUuidByDiscordId(String discordId) {
        String sql = "SELECT uuid FROM accounts WHERE discord_id = ? LIMIT 1";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, discordId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? UUID.fromString(rs.getString("uuid")) : null;
            }
        } catch (SQLException e) {
            logger.severe("lookupUuidByDiscordId(" + discordId + ") failed: " + e.getMessage());
            return null;
        }
    }

    public synchronized UUID lookupUuidByName(String name) {
        String sql = "SELECT uuid FROM accounts WHERE name = ? COLLATE NOCASE LIMIT 1";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? UUID.fromString(rs.getString("uuid")) : null;
            }
        } catch (SQLException e) {
            logger.severe("lookupUuidByName(" + name + ") failed: " + e.getMessage());
            return null;
        }
    }

    public synchronized void saveAccount(Account a) {
        String sql = """
            INSERT INTO accounts (uuid, name, password, discord_id, auto_login, registration_ip, last_ip, last_login)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(uuid) DO UPDATE SET
                name = excluded.name,
                password = excluded.password,
                discord_id = excluded.discord_id,
                auto_login = excluded.auto_login,
                last_ip = excluded.last_ip,
                last_login = excluded.last_login""";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, a.uuid().toString());
            ps.setString(2, a.name());
            ps.setString(3, a.passwordHash());
            ps.setString(4, a.discordId());
            ps.setInt(5, a.autoLogin() ? 1 : 0);
            ps.setString(6, a.registrationIp());
            ps.setString(7, a.lastIp());
            ps.setLong(8, a.lastLogin());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveAccount(" + a.uuid() + ") failed: " + e.getMessage());
        }
    }

    // -------------------------------------------------------------- chat prefs

    /** @return the player's saved chat tag/color, or {@link ChatPrefs#EMPTY} if none is stored. */
    public synchronized ChatPrefs loadChatPrefs(UUID uuid) {
        String sql = "SELECT tag, color FROM chat_prefs WHERE uuid = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return ChatPrefs.EMPTY;
                return new ChatPrefs(rs.getString("tag"), rs.getString("color"));
            }
        } catch (SQLException e) {
            logger.severe("loadChatPrefs(" + uuid + ") failed: " + e.getMessage());
            return ChatPrefs.EMPTY;
        }
    }

    public synchronized void saveChatPrefs(UUID uuid, ChatPrefs prefs) {
        String sql = """
            INSERT INTO chat_prefs (uuid, tag, color) VALUES (?, ?, ?)
            ON CONFLICT(uuid) DO UPDATE SET tag = excluded.tag, color = excluded.color""";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, prefs.tag());
            ps.setString(3, prefs.color());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveChatPrefs(" + uuid + ") failed: " + e.getMessage());
        }
    }

    /**
     * Deletes an account together with all of its child rows (homes, chat prefs, login attempts, sessions,
     * trusted IPs, and faction membership) in a single transaction. Doing this explicitly — rather than
     * relying on a schema FK cascade — keeps the child tables account-independent (needed for auth-disabled
     * servers) while ensuring a deleted / re-created account (e.g. a reused offline UUID) can never inherit
     * the previous owner's data. (Faction leadership is handled at the app layer by FactionManager, which
     * disbands a faction whose leader is deleted; this only removes the plain membership row.)
     */
    public synchronized void deleteAccount(UUID uuid) {
        String u = uuid.toString();
        try {
            connection.setAutoCommit(false);
            try (PreparedStatement attempts = connection.prepareStatement("DELETE FROM login_attempts WHERE uuid = ?");
                 PreparedStatement sessions = connection.prepareStatement("DELETE FROM sessions WHERE uuid = ?");
                 PreparedStatement homes = connection.prepareStatement("DELETE FROM homes WHERE uuid = ?");
                 PreparedStatement prefs = connection.prepareStatement("DELETE FROM chat_prefs WHERE uuid = ?");
                 PreparedStatement trusted = connection.prepareStatement("DELETE FROM trusted_ips WHERE uuid = ?");
                 PreparedStatement loginIps = connection.prepareStatement("DELETE FROM login_ips WHERE uuid = ?");
                 PreparedStatement loginPrefs = connection.prepareStatement("DELETE FROM login_prefs WHERE uuid = ?");
                 PreparedStatement member = connection.prepareStatement("DELETE FROM faction_members WHERE uuid = ?");
                 PreparedStatement account = connection.prepareStatement("DELETE FROM accounts WHERE uuid = ?")) {
                attempts.setString(1, u); attempts.executeUpdate();
                sessions.setString(1, u); sessions.executeUpdate();
                homes.setString(1, u); homes.executeUpdate();
                prefs.setString(1, u); prefs.executeUpdate();
                trusted.setString(1, u); trusted.executeUpdate();
                loginIps.setString(1, u); loginIps.executeUpdate();
                loginPrefs.setString(1, u); loginPrefs.executeUpdate();
                member.setString(1, u); member.executeUpdate();
                account.setString(1, u); account.executeUpdate();
            }
            connection.commit();
        } catch (SQLException e) {
            logger.severe("deleteAccount(" + uuid + ") failed: " + e.getMessage());
            try { connection.rollback(); } catch (SQLException ignored) { /* nothing to recover */ }
        } finally {
            try { connection.setAutoCommit(true); } catch (SQLException ignored) { /* connection closing */ }
        }
    }

    /**
     * Reassigns every SQL row keyed to {@code from} so it belongs to {@code to}, in a single transaction
     * (source-wins on collision). The mirror of {@link #deleteAccount} for the "move" case: same explicit
     * per-table enumeration and transaction discipline. See {@link Storage#transferPlayer} for semantics.
     */
    @Override
    public synchronized Map<String, Integer> transferPlayer(UUID from, UUID to, String toName) {
        Map<String, Integer> moved = new LinkedHashMap<>();
        if (from.equals(to)) return moved; // no-op guard: a self-transfer would delete the account it is "moving"
        String f = from.toString(), t = to.toString();
        try {
            connection.setAutoCommit(false);
            // (uuid, ip) tables: drop the destination's rows on a shared ip, then move the source's rows.
            for (String tbl : new String[]{"login_attempts", "sessions", "trusted_ips", "login_ips"}) {
                transferExec(connection, "DELETE FROM " + tbl + " WHERE uuid = ? AND ip IN (SELECT ip FROM " + tbl + " WHERE uuid = ?)", t, f);
                moved.put(tbl, transferExec(connection, "UPDATE " + tbl + " SET uuid = ? WHERE uuid = ?", t, f));
            }
            // homes (uuid, name COLLATE NOCASE): drop the destination's clashing home names, then move.
            transferExec(connection, "DELETE FROM homes WHERE uuid = ? AND name COLLATE NOCASE IN (SELECT name FROM homes WHERE uuid = ?)", t, f);
            moved.put("homes", transferExec(connection, "UPDATE homes SET uuid = ? WHERE uuid = ?", t, f));
            // uuid-PK tables: only drop the destination row when the SOURCE actually has one to replace it
            // (source-wins); otherwise the destination's row is preserved — an unconditional delete would be data loss.
            for (String tbl : new String[]{"chat_prefs", "login_prefs", "faction_members"}) {
                if (rowExists(connection, tbl, f)) transferExec(connection, "DELETE FROM " + tbl + " WHERE uuid = ?", t);
                moved.put(tbl, transferExec(connection, "UPDATE " + tbl + " SET uuid = ? WHERE uuid = ?", t, f));
            }
            // accounts (uuid PK): same rule — only replace the destination account when the source has one.
            if (rowExists(connection, "accounts", f)) transferExec(connection, "DELETE FROM accounts WHERE uuid = ?", t);
            moved.put("accounts", transferExec(connection, "UPDATE accounts SET uuid = ?, name = ? WHERE uuid = ?", t, toName, f));
            // factions.leader is a UUID held in a value column (not a PK) — repoint any led faction.
            moved.put("factions(leader)", transferExec(connection, "UPDATE factions SET leader = ? WHERE leader = ?", t, f));
            connection.commit();
            return moved;
        } catch (SQLException e) {
            try { connection.rollback(); } catch (SQLException ignored) { /* nothing committed */ }
            throw new DbAdmin.DbAdminException("Transfer failed: " + e.getMessage(), e);
        } finally {
            try { connection.setAutoCommit(true); } catch (SQLException ignored) { /* connection closing */ }
        }
    }

    /** Run a parameterised UPDATE/DELETE (all String params) on {@code c}; returns rows affected. */
    private static int transferExec(Connection c, String sql, String... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setString(i + 1, params[i]);
            return ps.executeUpdate();
        }
    }

    /** True if {@code table} has a row for player {@code uuid} — keeps source-wins from deleting an unmatched
     *  destination row (a source with no row there must never wipe the destination's). */
    private static boolean rowExists(Connection c, String table, String uuid) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM " + table + " WHERE uuid = ? LIMIT 1")) {
            ps.setString(1, uuid);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /**
     * Write a consistent whole-database snapshot to {@code target} using SQLite's {@code VACUUM INTO}, which produces
     * a self-contained copy regardless of WAL state (a plain file-copy of {@code tricore.db} could be torn/stale in
     * WAL mode). Returns true (a file was written). Used as the DB rollback point before a player-data transfer.
     */
    @Override
    public synchronized boolean backupTo(File target) {
        String path = target.getAbsolutePath().replace('\\', '/').replace("'", "''");
        try (Statement st = connection.createStatement()) {
            st.execute("VACUUM INTO '" + path + "'");
            return true;
        } catch (SQLException e) {
            throw new DbAdmin.DbAdminException("DB snapshot failed: " + e.getMessage(), e);
        }
    }

    // --------------------------------------------------------- login throttle (brute-force lockout)

    /**
     * @return the epoch-millis a login lockout for {@code uuid}+{@code ip} expires, or {@code 0} if the
     *         pair is not currently locked (never locked or the lockout has passed).
     */
    public synchronized long loginLockedUntil(UUID uuid, String ip, long now) {
        String sql = "SELECT locked_until FROM login_attempts WHERE uuid = ? AND ip = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip == null ? "" : ip);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return 0L;
                long until = rs.getLong("locked_until");
                return until > now ? until : 0L;
            }
        } catch (SQLException e) {
            logger.severe("loginLockedUntil(" + uuid + ") failed: " + e.getMessage());
            return 0L;
        }
    }

    /**
     * Records a failed login for {@code uuid}+{@code ip} using a rolling window and returns the updated
     * throttle state. Persisted so reconnecting cannot reset the allowance. Callers pass
     * {@code threshold > 0}; hitting it starts a lockout and resets the window counter. When
     * {@code backoff} is on, each successive lockout for the pair lasts longer:
     * {@code min(maxLockoutMillis, baseLockoutMillis * 2^(lockoutCount-1))}.
     */
    public synchronized LoginThrottle recordFailedLogin(UUID uuid, String ip, long now, long windowMillis,
                                                        int threshold, long baseLockoutMillis,
                                                        long maxLockoutMillis, boolean backoff) {
        String key = uuid.toString();
        String ipv = ip == null ? "" : ip;
        int failCount = 0;
        long windowStart = now;
        long existingLock = 0L;
        int lockoutCount = 0;

        String sel = "SELECT fail_count, window_start, locked_until, lockout_count "
                + "FROM login_attempts WHERE uuid = ? AND ip = ?";
        try (PreparedStatement ps = connection.prepareStatement(sel)) {
            ps.setString(1, key);
            ps.setString(2, ipv);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    failCount = rs.getInt("fail_count");
                    windowStart = rs.getLong("window_start");
                    existingLock = rs.getLong("locked_until");
                    lockoutCount = rs.getInt("lockout_count");
                }
            }
        } catch (SQLException e) {
            logger.severe("recordFailedLogin(read) failed: " + e.getMessage());
        }

        // Defensive: never overwrite a still-active lockout with a fresh (sub-threshold) count.
        // login() already refuses while locked, so this only matters as a belt-and-braces guard.
        if (existingLock > now) {
            return new LoginThrottle(true, existingLock, 0);
        }

        // Roll the window over if the last failure is older than the window length.
        if (now - windowStart > windowMillis) {
            failCount = 0;
            windowStart = now;
        }
        failCount++;

        boolean locked = false;
        long lockedUntil = 0L;
        int remaining;
        if (failCount >= threshold) {
            lockoutCount++;
            long duration = baseLockoutMillis;
            if (backoff) {
                int shift = Math.min(lockoutCount - 1, 20); // cap so the shift can't overflow
                duration = Math.min(maxLockoutMillis, baseLockoutMillis * (1L << shift));
            }
            lockedUntil = now + duration;
            locked = true;
            remaining = 0;
            // Fresh window allowance once the lockout expires; lockoutCount persists to escalate repeats.
            failCount = 0;
            windowStart = now;
        } else {
            remaining = threshold - failCount;
        }

        String up = """
            INSERT INTO login_attempts (uuid, ip, fail_count, window_start, locked_until, lockout_count)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT(uuid, ip) DO UPDATE SET
                fail_count = excluded.fail_count,
                window_start = excluded.window_start,
                locked_until = excluded.locked_until,
                lockout_count = excluded.lockout_count""";
        try (PreparedStatement ps = connection.prepareStatement(up)) {
            ps.setString(1, key);
            ps.setString(2, ipv);
            ps.setInt(3, failCount);
            ps.setLong(4, windowStart);
            ps.setLong(5, lockedUntil);
            ps.setInt(6, lockoutCount);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("recordFailedLogin(write) failed: " + e.getMessage());
        }
        return new LoginThrottle(locked, lockedUntil, remaining);
    }

    /** Clears every login-attempt/lockout row for a player (on successful login or admin force-login/unlock). */
    public synchronized void clearLoginAttempts(UUID uuid) {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM login_attempts WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("clearLoginAttempts(" + uuid + ") failed: " + e.getMessage());
        }
    }

    /** Clears every login-attempt/lockout row for an IP (admin {@code /authadmin unlock <ip>}). @return rows cleared. */
    public synchronized int clearLoginAttemptsByIp(String ip) {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM login_attempts WHERE ip = ?")) {
            ps.setString(1, ip);
            return ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("clearLoginAttemptsByIp(" + ip + ") failed: " + e.getMessage());
            return 0;
        }
    }

    // ------------------------------------------------------------------- sessions

    /** Creates or refreshes the (uuid, ip) session, un-revoked and valid until {@code expires}. */
    public synchronized void saveSession(UUID uuid, String ip, long created, long expires) {
        String sql = """
            INSERT INTO sessions (uuid, ip, created, expires, revoked)
            VALUES (?, ?, ?, ?, 0)
            ON CONFLICT(uuid, ip) DO UPDATE SET created = excluded.created, expires = excluded.expires, revoked = 0""";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip == null ? "" : ip);
            ps.setLong(3, created);
            ps.setLong(4, expires);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveSession(" + uuid + ") failed: " + e.getMessage());
        }
    }

    /** @return true if a non-revoked, unexpired session exists for {@code uuid}+{@code ip}. */
    public synchronized boolean sessionValid(UUID uuid, String ip, long now) {
        String sql = "SELECT expires, revoked FROM sessions WHERE uuid = ? AND ip = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip == null ? "" : ip);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return false;
                return rs.getInt("revoked") == 0 && rs.getLong("expires") > now;
            }
        } catch (SQLException e) {
            logger.severe("sessionValid(" + uuid + ") failed: " + e.getMessage());
            return false;
        }
    }

    /** Revokes every session for a player (logout, password change, unregister, admin logout). */
    public synchronized void revokeSessions(UUID uuid) {
        try (PreparedStatement ps = connection.prepareStatement("UPDATE sessions SET revoked = 1 WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("revokeSessions(" + uuid + ") failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------- audit log

    public synchronized void insertAudit(long ts, String actor, String ip, String action, String target, String detail) {
        String sql = "INSERT INTO audit_log (ts, actor, ip, action, target, detail) VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, ts);
            ps.setString(2, actor);
            ps.setString(3, ip);
            ps.setString(4, action);
            ps.setString(5, target);
            ps.setString(6, detail);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("insertAudit(" + action + ") failed: " + e.getMessage());
        }
    }

    /** @return the most recent {@code limit} audit rows (newest first), optionally filtered by target. */
    public synchronized java.util.List<AuditEntry> recentAudit(String target, int limit) {
        java.util.List<AuditEntry> out = new java.util.ArrayList<>();
        String sql = target == null
                ? "SELECT ts, actor, ip, action, target, detail FROM audit_log ORDER BY id DESC LIMIT ?"
                : "SELECT ts, actor, ip, action, target, detail FROM audit_log WHERE target = ? COLLATE NOCASE ORDER BY id DESC LIMIT ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            if (target == null) {
                ps.setInt(1, limit);
            } else {
                ps.setString(1, target);
                ps.setInt(2, limit);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new AuditEntry(rs.getLong("ts"), rs.getString("actor"), rs.getString("ip"),
                            rs.getString("action"), rs.getString("target"), rs.getString("detail")));
                }
            }
        } catch (SQLException e) {
            logger.severe("recentAudit() failed: " + e.getMessage());
        }
        return out;
    }

    // ------------------------------------------------------------------- alt detection

    /** @return the account names whose last-login IP equals {@code ip} (alt-account signal for P2-6). */
    public synchronized java.util.List<String> namesWithLastIp(String ip) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (ip == null || ip.isBlank()) return out;
        try (PreparedStatement ps = connection.prepareStatement("SELECT name FROM accounts WHERE last_ip = ?")) {
            ps.setString(1, ip);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString("name"));
            }
        } catch (SQLException e) {
            logger.severe("namesWithLastIp(" + ip + ") failed: " + e.getMessage());
        }
        return out;
    }

    // ------------------------------------------------------------------- homes

    /** @return an insertion-ordered map of home name -> home for the given player. */
    public synchronized Map<String, Home> loadHomes(UUID uuid) {
        Map<String, Home> homes = new LinkedHashMap<>();
        String sql = "SELECT name, world, x, y, z, yaw, pitch FROM homes WHERE uuid = ? ORDER BY name";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Home h = new Home(rs.getString("name"), rs.getString("world"),
                            rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"),
                            rs.getFloat("yaw"), rs.getFloat("pitch"));
                    homes.put(h.name().toLowerCase(), h);
                }
            }
        } catch (SQLException e) {
            logger.severe("loadHomes(" + uuid + ") failed: " + e.getMessage());
        }
        return homes;
    }

    public synchronized void saveHome(UUID uuid, Home h) {
        String sql = """
            INSERT INTO homes (uuid, name, world, x, y, z, yaw, pitch)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(uuid, name) DO UPDATE SET
                world = excluded.world, x = excluded.x, y = excluded.y, z = excluded.z,
                yaw = excluded.yaw, pitch = excluded.pitch""";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, h.name());
            ps.setString(3, h.world());
            ps.setDouble(4, h.x());
            ps.setDouble(5, h.y());
            ps.setDouble(6, h.z());
            ps.setFloat(7, h.yaw());
            ps.setFloat(8, h.pitch());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveHome(" + uuid + ", " + h.name() + ") failed: " + e.getMessage());
        }
    }

    public synchronized void deleteHome(UUID uuid, String name) {
        try (PreparedStatement ps =
                     connection.prepareStatement("DELETE FROM homes WHERE uuid = ? AND name = ? COLLATE NOCASE")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, name);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("deleteHome(" + uuid + ", " + name + ") failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------- warps

    /** @return an insertion-ordered map of lowercased warp name -> warp for every server warp. */
    public synchronized Map<String, Warp> loadWarps() {
        Map<String, Warp> warps = new LinkedHashMap<>();
        String sql = "SELECT name, world, x, y, z, yaw, pitch, created_by, restricted FROM warps ORDER BY name";
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                Warp w = new Warp(rs.getString("name"), rs.getString("world"),
                        rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"),
                        rs.getFloat("yaw"), rs.getFloat("pitch"),
                        rs.getString("created_by"), rs.getInt("restricted") != 0);
                warps.put(w.name().toLowerCase(java.util.Locale.ROOT), w);
            }
        } catch (SQLException e) {
            logger.severe("loadWarps() failed: " + e.getMessage());
        }
        return warps;
    }

    public synchronized void saveWarp(Warp w) {
        String sql = """
            INSERT INTO warps (name, world, x, y, z, yaw, pitch, created_by, restricted)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(name) DO UPDATE SET
                world = excluded.world, x = excluded.x, y = excluded.y, z = excluded.z,
                yaw = excluded.yaw, pitch = excluded.pitch,
                created_by = excluded.created_by, restricted = excluded.restricted""";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, w.name());
            ps.setString(2, w.world());
            ps.setDouble(3, w.x());
            ps.setDouble(4, w.y());
            ps.setDouble(5, w.z());
            ps.setFloat(6, w.yaw());
            ps.setFloat(7, w.pitch());
            ps.setString(8, w.createdBy());
            ps.setInt(9, w.restricted() ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveWarp(" + w.name() + ") failed: " + e.getMessage());
        }
    }

    public synchronized void deleteWarp(String name) {
        try (PreparedStatement ps =
                     connection.prepareStatement("DELETE FROM warps WHERE name = ? COLLATE NOCASE")) {
            ps.setString(1, name);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("deleteWarp(" + name + ") failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------- factions

    @Override
    public synchronized java.util.List<FactionRow> loadFactions() {
        java.util.List<FactionRow> out = new java.util.ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT name, tag, color, leader, created, bold, italic FROM factions ORDER BY name")) {
            while (rs.next()) {
                out.add(new FactionRow(rs.getString("name"), rs.getString("tag"), rs.getString("color"),
                        rs.getString("leader"), rs.getLong("created"),
                        rs.getInt("bold") != 0, rs.getInt("italic") != 0));
            }
        } catch (SQLException e) {
            logger.severe("loadFactions() failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public synchronized Map<UUID, String> loadFactionMembers() {
        Map<UUID, String> out = new java.util.HashMap<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, faction FROM faction_members")) {
            while (rs.next()) {
                try {
                    out.put(UUID.fromString(rs.getString("uuid")), rs.getString("faction"));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (SQLException e) {
            logger.severe("loadFactionMembers() failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public synchronized java.util.List<RelationRow> loadFactionRelations() {
        java.util.List<RelationRow> out = new java.util.ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT faction, other, relation FROM faction_relations")) {
            while (rs.next()) {
                out.add(new RelationRow(rs.getString("faction"), rs.getString("other"), rs.getString("relation")));
            }
        } catch (SQLException e) {
            logger.severe("loadFactionRelations() failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public synchronized void saveFaction(FactionRow r) {
        String sql = """
            INSERT INTO factions (name, tag, color, leader, created, bold, italic) VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(name) DO UPDATE SET tag = excluded.tag, color = excluded.color, leader = excluded.leader,
                bold = excluded.bold, italic = excluded.italic""";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, r.name());
            ps.setString(2, r.tag());
            ps.setString(3, r.color());
            ps.setString(4, r.leader());
            ps.setLong(5, r.created());
            ps.setInt(6, r.bold() ? 1 : 0);
            ps.setInt(7, r.italic() ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveFaction(" + r.name() + ") failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized void deleteFaction(String name) {
        try {
            connection.setAutoCommit(false);
            try (PreparedStatement f = connection.prepareStatement("DELETE FROM factions WHERE name = ? COLLATE NOCASE");
                 PreparedStatement m = connection.prepareStatement("DELETE FROM faction_members WHERE faction = ? COLLATE NOCASE");
                 PreparedStatement ec = connection.prepareStatement("DELETE FROM faction_echest WHERE faction = ? COLLATE NOCASE");
                 PreparedStatement ro = connection.prepareStatement("DELETE FROM faction_roles WHERE faction = ? COLLATE NOCASE");
                 PreparedStatement hi = connection.prepareStatement("DELETE FROM faction_history WHERE faction = ? COLLATE NOCASE");
                 PreparedStatement wr = connection.prepareStatement("DELETE FROM faction_wars WHERE faction_a = ? COLLATE NOCASE OR faction_b = ? COLLATE NOCASE");
                 PreparedStatement r = connection.prepareStatement("DELETE FROM faction_relations WHERE faction = ? COLLATE NOCASE OR other = ? COLLATE NOCASE")) {
                f.setString(1, name); f.executeUpdate();
                m.setString(1, name); m.executeUpdate();
                ec.setString(1, name); ec.executeUpdate();
                ro.setString(1, name); ro.executeUpdate();
                hi.setString(1, name); hi.executeUpdate();
                wr.setString(1, name); wr.setString(2, name); wr.executeUpdate();
                r.setString(1, name); r.setString(2, name); r.executeUpdate();
            }
            connection.commit();
        } catch (SQLException e) {
            logger.severe("deleteFaction(" + name + ") failed: " + e.getMessage());
            try { connection.rollback(); } catch (SQLException ignored) { }
        } finally {
            try { connection.setAutoCommit(true); } catch (SQLException ignored) { }
        }
    }

    @Override
    public synchronized void setFactionMember(UUID uuid, String factionName) {
        String sql = "INSERT INTO faction_members (uuid, faction) VALUES (?, ?) "
                + "ON CONFLICT(uuid) DO UPDATE SET faction = excluded.faction";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, factionName);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("setFactionMember failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized void removeFactionMember(UUID uuid) {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM faction_members WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("removeFactionMember failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized void setFactionRelation(String faction, String other, String relation) {
        String sql = "INSERT INTO faction_relations (faction, other, relation) VALUES (?, ?, ?) "
                + "ON CONFLICT(faction, other) DO UPDATE SET relation = excluded.relation";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, faction);
            ps.setString(2, other);
            ps.setString(3, relation);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("setFactionRelation failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized void clearFactionRelation(String faction, String other) {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM faction_relations WHERE faction = ? COLLATE NOCASE AND other = ? COLLATE NOCASE")) {
            ps.setString(1, faction);
            ps.setString(2, other);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("clearFactionRelation failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------- faction history

    @Override
    public synchronized void addFactionHistory(String faction, long ts, String type, String actor, String detail) {
        String sql = "INSERT INTO faction_history (faction, ts, type, actor, detail) VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, faction);
            ps.setLong(2, ts);
            ps.setString(3, type);
            ps.setString(4, actor);
            ps.setString(5, detail);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("addFactionHistory failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized java.util.List<FactionHistoryRow> loadFactionHistory(String faction, int limit) {
        java.util.List<FactionHistoryRow> out = new java.util.ArrayList<>();
        String sql = "SELECT id, faction, ts, type, actor, detail FROM faction_history "
                + "WHERE faction = ? COLLATE NOCASE ORDER BY id DESC LIMIT ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, faction);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new FactionHistoryRow(rs.getLong("id"), rs.getString("faction"), rs.getLong("ts"),
                            rs.getString("type"), rs.getString("actor"), rs.getString("detail")));
                }
            }
        } catch (SQLException e) {
            logger.severe("loadFactionHistory failed: " + e.getMessage());
        }
        return out;
    }

    // ------------------------------------------------------------------- faction wars

    @Override
    public synchronized java.util.List<WarRow> loadWars() {
        java.util.List<WarRow> out = new java.util.ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT faction_a, faction_b, state, objective, prep_until, active_until, "
                     + "score_a, score_b, target_score FROM faction_wars")) {
            while (rs.next()) {
                out.add(new WarRow(rs.getString("faction_a"), rs.getString("faction_b"), rs.getString("state"),
                        rs.getString("objective"), rs.getLong("prep_until"), rs.getLong("active_until"),
                        rs.getInt("score_a"), rs.getInt("score_b"), rs.getInt("target_score")));
            }
        } catch (SQLException e) {
            logger.severe("loadWars failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public synchronized void saveWar(WarRow r) {
        String sql = """
            INSERT INTO faction_wars (faction_a, faction_b, state, objective, prep_until, active_until,
                score_a, score_b, target_score) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(faction_a, faction_b) DO UPDATE SET state = excluded.state, objective = excluded.objective,
                prep_until = excluded.prep_until, active_until = excluded.active_until,
                score_a = excluded.score_a, score_b = excluded.score_b, target_score = excluded.target_score""";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, r.factionA());
            ps.setString(2, r.factionB());
            ps.setString(3, r.state());
            ps.setString(4, r.objective());
            ps.setLong(5, r.prepUntil());
            ps.setLong(6, r.activeUntil());
            ps.setInt(7, r.scoreA());
            ps.setInt(8, r.scoreB());
            ps.setInt(9, r.targetScore());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveWar failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized void deleteWar(String factionA, String factionB) {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM faction_wars WHERE faction_a = ? COLLATE NOCASE AND faction_b = ? COLLATE NOCASE")) {
            ps.setString(1, factionA);
            ps.setString(2, factionB);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("deleteWar failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------- faction roles (RBAC)

    @Override
    public synchronized java.util.List<FactionRoleRow> loadFactionRoles() {
        java.util.List<FactionRoleRow> out = new java.util.ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT faction, name, rank, perms FROM faction_roles")) {
            while (rs.next()) {
                out.add(new FactionRoleRow(rs.getString("faction"), rs.getString("name"),
                        rs.getInt("rank"), rs.getInt("perms")));
            }
        } catch (SQLException e) {
            logger.severe("loadFactionRoles() failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public synchronized Map<UUID, String> loadFactionMemberRoles() {
        Map<UUID, String> out = new java.util.HashMap<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, role FROM faction_members WHERE role IS NOT NULL")) {
            while (rs.next()) {
                try {
                    out.put(UUID.fromString(rs.getString("uuid")), rs.getString("role"));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (SQLException e) {
            logger.severe("loadFactionMemberRoles() failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public synchronized void saveFactionRole(FactionRoleRow r) {
        String sql = "INSERT INTO faction_roles (faction, name, rank, perms) VALUES (?, ?, ?, ?) "
                + "ON CONFLICT(faction, name) DO UPDATE SET rank = excluded.rank, perms = excluded.perms";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, r.faction());
            ps.setString(2, r.name());
            ps.setInt(3, r.rank());
            ps.setInt(4, r.perms());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveFactionRole() failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized void deleteFactionRole(String faction, String name) {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM faction_roles WHERE faction = ? COLLATE NOCASE AND name = ? COLLATE NOCASE")) {
            ps.setString(1, faction);
            ps.setString(2, name);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("deleteFactionRole() failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized void setFactionMemberRole(UUID uuid, String role) {
        // The member row is guaranteed to exist (setFactionMember runs first on the same FIFO executor).
        try (PreparedStatement ps = connection.prepareStatement("UPDATE faction_members SET role = ? WHERE uuid = ?")) {
            ps.setString(1, role);
            ps.setString(2, uuid.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("setFactionMemberRole() failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------- faction ender chest

    @Override
    public synchronized String loadFactionEchest(String name) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT data FROM faction_echest WHERE faction = ? COLLATE NOCASE")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString("data") : null;
            }
        } catch (SQLException e) {
            logger.severe("loadFactionEchest(" + name + ") failed: " + e.getMessage());
            return null;
        }
    }

    @Override
    public synchronized void saveFactionEchest(String name, String data) {
        String sql = "INSERT INTO faction_echest (faction, data, updated) VALUES (?, ?, ?) "
                + "ON CONFLICT(faction) DO UPDATE SET data = excluded.data, updated = excluded.updated";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setString(2, data);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveFactionEchest(" + name + ") failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized Map<String, String> allFactionEchests() {
        Map<String, String> out = new java.util.HashMap<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT faction, data FROM faction_echest")) {
            while (rs.next()) out.put(rs.getString("faction"), rs.getString("data"));
        } catch (SQLException e) {
            logger.severe("allFactionEchests() failed: " + e.getMessage());
        }
        return out;
    }

    // ------------------------------------------------------------------- trusted IPs (P2-6)

    @Override
    public synchronized boolean isTrustedIp(UUID uuid, String ip) {
        if (ip == null || ip.isBlank()) return false;
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT 1 FROM trusted_ips WHERE uuid = ? AND ip = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            logger.severe("isTrustedIp(" + uuid + ") failed: " + e.getMessage());
            return false;
        }
    }

    @Override
    public synchronized void addTrustedIp(UUID uuid, String ip) {
        if (ip == null || ip.isBlank()) return;
        String sql = "INSERT INTO trusted_ips (uuid, ip, added) VALUES (?, ?, ?) "
                + "ON CONFLICT(uuid, ip) DO NOTHING";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("addTrustedIp(" + uuid + ") failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------- IP-based auto-login

    @Override
    public synchronized boolean isLoginIp(UUID uuid, String ip) {
        if (ip == null || ip.isBlank()) return false;
        try (PreparedStatement ps = connection.prepareStatement("SELECT 1 FROM login_ips WHERE uuid = ? AND ip = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            logger.severe("isLoginIp(" + uuid + ") failed: " + e.getMessage());
            return false;
        }
    }

    @Override
    public synchronized java.util.List<String> listLoginIps(UUID uuid) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT ip FROM login_ips WHERE uuid = ? ORDER BY added")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString("ip"));
            }
        } catch (SQLException e) {
            logger.severe("listLoginIps(" + uuid + ") failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public synchronized void addLoginIp(UUID uuid, String ip) {
        if (ip == null || ip.isBlank()) return;
        String sql = "INSERT INTO login_ips (uuid, ip, added) VALUES (?, ?, ?) ON CONFLICT(uuid, ip) DO NOTHING";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("addLoginIp(" + uuid + ") failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized boolean removeLoginIp(UUID uuid, String ip) {
        if (ip == null || ip.isBlank()) return false;
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM login_ips WHERE uuid = ? AND ip = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            logger.severe("removeLoginIp(" + uuid + ") failed: " + e.getMessage());
            return false;
        }
    }

    @Override
    public synchronized LoginPrefs loadLoginPrefs(UUID uuid) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT remember_ip, ip_remembered FROM login_prefs WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return LoginPrefs.DEFAULT;
                return new LoginPrefs(rs.getInt("remember_ip") != 0, rs.getInt("ip_remembered") != 0);
            }
        } catch (SQLException e) {
            logger.severe("loadLoginPrefs(" + uuid + ") failed: " + e.getMessage());
            return LoginPrefs.DEFAULT;
        }
    }

    @Override
    public synchronized void saveLoginPrefs(UUID uuid, boolean rememberIp, boolean ipInitialized) {
        String sql = "INSERT INTO login_prefs (uuid, remember_ip, ip_remembered) VALUES (?, ?, ?) "
                + "ON CONFLICT(uuid) DO UPDATE SET remember_ip = excluded.remember_ip, ip_remembered = excluded.ip_remembered";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setInt(2, rememberIp ? 1 : 0);
            ps.setInt(3, ipInitialized ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveLoginPrefs(" + uuid + ") failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------- bulk export (migration)

    @Override
    public synchronized java.util.List<Account> allAccounts() {
        java.util.List<Account> out = new java.util.ArrayList<>();
        String sql = "SELECT uuid, name, password, discord_id, auto_login, registration_ip, last_ip, last_login FROM accounts";
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                try {
                    out.add(new Account(UUID.fromString(rs.getString("uuid")), rs.getString("name"),
                            rs.getString("password"), rs.getString("discord_id"), rs.getInt("auto_login") != 0,
                            rs.getString("registration_ip"), rs.getString("last_ip"), rs.getLong("last_login")));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (SQLException e) {
            logger.severe("allAccounts() failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public synchronized Map<UUID, Map<String, Home>> allHomes() {
        Map<UUID, Map<String, Home>> out = new java.util.HashMap<>();
        String sql = "SELECT uuid, name, world, x, y, z, yaw, pitch FROM homes";
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                UUID uuid;
                try {
                    uuid = UUID.fromString(rs.getString("uuid"));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                Home h = new Home(rs.getString("name"), rs.getString("world"),
                        rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"),
                        rs.getFloat("yaw"), rs.getFloat("pitch"));
                out.computeIfAbsent(uuid, k -> new LinkedHashMap<>()).put(h.name().toLowerCase(), h);
            }
        } catch (SQLException e) {
            logger.severe("allHomes() failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public synchronized Map<UUID, ChatPrefs> allChatPrefs() {
        Map<UUID, ChatPrefs> out = new java.util.HashMap<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, tag, color FROM chat_prefs")) {
            while (rs.next()) {
                try {
                    out.put(UUID.fromString(rs.getString("uuid")),
                            new ChatPrefs(rs.getString("tag"), rs.getString("color")));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (SQLException e) {
            logger.severe("allChatPrefs() failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public synchronized java.util.List<String[]> allTrustedIps() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, ip FROM trusted_ips")) {
            while (rs.next()) out.add(new String[]{rs.getString("uuid"), rs.getString("ip")});
        } catch (SQLException e) {
            logger.severe("allTrustedIps() failed: " + e.getMessage());
        }
        return out;
    }

    // ---- admin DB browser (web dashboard) — same single connection + lock as every other op ----

    @Override
    public synchronized List<String> adminTables() {
        return DbAdmin.tables(connection);
    }

    @Override
    public synchronized List<DbAdmin.Column> adminColumns(String table) {
        return DbAdmin.columns(connection, table);
    }

    @Override
    public synchronized DbAdmin.Page adminSelect(String table, String search, Map<String, String> equals,
                                                 int limit, int offset) {
        return DbAdmin.select(connection, table, search, equals, limit, offset);
    }

    @Override
    public synchronized int adminUpdate(String table, Map<String, String> where, Map<String, String> set) {
        return DbAdmin.update(connection, table, where, set);
    }

    @Override
    public synchronized int adminDelete(String table, Map<String, String> where) {
        return DbAdmin.delete(connection, table, where);
    }
}
