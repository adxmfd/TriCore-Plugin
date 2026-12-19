package com.tricore.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * MySQL/MariaDB {@link Storage} backend (P5-2), selected by {@code storage.type: mysql}. Uses a HikariCP
 * pool (a connection per operation, so no external synchronization is needed) and MySQL dialect SQL
 * (AUTO_INCREMENT, {@code ON DUPLICATE KEY UPDATE}). Text columns use the pool's default case-insensitive
 * collation, matching SQLite's {@code COLLATE NOCASE} name/warp lookups. Removes the single-writer limit
 * and is the prerequisite for cross-server sync. The MariaDB driver (LGPL) speaks the MySQL protocol.
 */
public final class MySqlStorage implements Storage {

    private final Logger logger;
    private final String host;
    private final int port;
    private final String database;
    private final String username;
    private final String password;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TriCore-Storage");
        t.setDaemon(true);
        return t;
    });
    private HikariDataSource pool;

    public MySqlStorage(Logger logger, String host, int port, String database, String username, String password) {
        this.logger = logger;
        this.host = host;
        this.port = port;
        this.database = database;
        this.username = username;
        this.password = password;
    }

    @Override
    public void connect() throws SQLException {
        HikariConfig cfg = new HikariConfig();
        // MariaDB driver speaks MySQL; jdbc:mariadb URL works against both MySQL and MariaDB servers.
        cfg.setJdbcUrl("jdbc:mariadb://" + host + ":" + port + "/" + database);
        cfg.setUsername(username);
        cfg.setPassword(password);
        cfg.setPoolName("TriCore-Hikari");
        cfg.setMaximumPoolSize(10);
        cfg.addDataSourceProperty("cachePrepStmts", "true");
        try {
            pool = new HikariDataSource(cfg);
        } catch (RuntimeException e) {
            throw new SQLException("Could not open MySQL pool: " + e.getMessage(), e);
        }
        createSchema();
        migrate();
    }

    /** Additive column migrations for MySQL databases created by an earlier TriCore version. */
    private void migrate() throws SQLException {
        if (!columnExists("factions", "bold")) {
            exec("ALTER TABLE factions ADD COLUMN bold TINYINT NOT NULL DEFAULT 0");
            exec("ALTER TABLE factions ADD COLUMN italic TINYINT NOT NULL DEFAULT 0");
        }
        if (!columnExists("faction_members", "role")) {
            exec("ALTER TABLE faction_members ADD COLUMN role VARCHAR(32) NULL");
        }
        // Season 2: faction prestige + identity columns (faction_points/faction_history via createSchema).
    }

    private void exec(String sql) throws SQLException {
        try (Connection c = pool.getConnection(); Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private boolean columnExists(String table, String column) throws SQLException {
        String q = "SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND COLUMN_NAME = ?";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(q)) {
            ps.setString(1, database);
            ps.setString(2, table);
            ps.setString(3, column);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    // Table option pinning a case-insensitive collation so name/warp/faction lookups match SQLite's
    // COLLATE NOCASE regardless of the server's default collation (utf8mb4_general_ci is case-insensitive).
    private static final String CI = ") DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci";

    private void createSchema() throws SQLException {
        try (Connection c = pool.getConnection(); Statement st = c.createStatement()) {
            st.execute("""
                CREATE TABLE IF NOT EXISTS accounts (
                    uuid            VARCHAR(36) PRIMARY KEY,
                    name            VARCHAR(32) NOT NULL,
                    password        VARCHAR(255) NOT NULL,
                    discord_id      VARCHAR(32),
                    auto_login      TINYINT NOT NULL DEFAULT 0,
                    registration_ip VARCHAR(64),
                    last_ip         VARCHAR(64),
                    last_login      BIGINT NOT NULL DEFAULT 0,
                    INDEX idx_accounts_name (name),
                    INDEX idx_accounts_discord (discord_id),
                    INDEX idx_accounts_last_ip (last_ip)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS homes (
                    uuid   VARCHAR(36) NOT NULL,
                    name   VARCHAR(32) NOT NULL,
                    world  VARCHAR(64) NOT NULL,
                    x      DOUBLE NOT NULL, y DOUBLE NOT NULL, z DOUBLE NOT NULL,
                    yaw    FLOAT NOT NULL, pitch FLOAT NOT NULL,
                    PRIMARY KEY (uuid, name)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS chat_prefs (
                    uuid  VARCHAR(36) PRIMARY KEY,
                    tag   VARCHAR(64),
                    color VARCHAR(32)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS warps (
                    name       VARCHAR(32) PRIMARY KEY,
                    world      VARCHAR(64) NOT NULL,
                    x          DOUBLE NOT NULL, y DOUBLE NOT NULL, z DOUBLE NOT NULL,
                    yaw        FLOAT NOT NULL, pitch FLOAT NOT NULL,
                    created_by VARCHAR(48),
                    restricted TINYINT NOT NULL DEFAULT 0
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS login_attempts (
                    uuid          VARCHAR(36) NOT NULL,
                    ip            VARCHAR(64) NOT NULL,
                    fail_count    INT NOT NULL DEFAULT 0,
                    window_start  BIGINT NOT NULL DEFAULT 0,
                    locked_until  BIGINT NOT NULL DEFAULT 0,
                    lockout_count INT NOT NULL DEFAULT 0,
                    PRIMARY KEY (uuid, ip)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS sessions (
                    uuid    VARCHAR(36) NOT NULL,
                    ip      VARCHAR(64) NOT NULL,
                    created BIGINT NOT NULL,
                    expires BIGINT NOT NULL,
                    revoked TINYINT NOT NULL DEFAULT 0,
                    PRIMARY KEY (uuid, ip)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS audit_log (
                    id     BIGINT AUTO_INCREMENT PRIMARY KEY,
                    ts     BIGINT NOT NULL,
                    actor  VARCHAR(48),
                    ip     VARCHAR(64),
                    action VARCHAR(48) NOT NULL,
                    target VARCHAR(48),
                    detail VARCHAR(512),
                    INDEX idx_audit_target (target),
                    INDEX idx_audit_ts (ts)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS factions (
                    name    VARCHAR(32) PRIMARY KEY,
                    tag     VARCHAR(16) NOT NULL,
                    color   VARCHAR(32),
                    leader  VARCHAR(36),
                    created BIGINT NOT NULL DEFAULT 0,
                    bold    TINYINT NOT NULL DEFAULT 0,
                    italic  TINYINT NOT NULL DEFAULT 0
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_members (
                    uuid    VARCHAR(36) PRIMARY KEY,
                    faction VARCHAR(32) NOT NULL,
                    role    VARCHAR(32) NULL,
                    INDEX idx_faction_members (faction)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_relations (
                    faction  VARCHAR(32) NOT NULL,
                    other    VARCHAR(32) NOT NULL,
                    relation VARCHAR(16) NOT NULL,
                    PRIMARY KEY (faction, other)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_roles (
                    faction VARCHAR(32) NOT NULL,
                    name    VARCHAR(32) NOT NULL,
                    `rank`  INT NOT NULL DEFAULT 0,
                    perms   INT NOT NULL DEFAULT 0,
                    PRIMARY KEY (faction, name)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_echest (
                    faction VARCHAR(32) PRIMARY KEY,
                    data    MEDIUMTEXT,
                    updated BIGINT NOT NULL DEFAULT 0
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_history (
                    id      BIGINT AUTO_INCREMENT PRIMARY KEY,
                    faction VARCHAR(32) NOT NULL,
                    ts      BIGINT NOT NULL,
                    type    VARCHAR(32) NOT NULL,
                    actor   VARCHAR(48),
                    detail  VARCHAR(512),
                    INDEX idx_faction_history (faction, id)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS faction_wars (
                    faction_a    VARCHAR(32) NOT NULL,
                    faction_b    VARCHAR(32) NOT NULL,
                    state        VARCHAR(16) NOT NULL,
                    objective    VARCHAR(16) NOT NULL,
                    prep_until   BIGINT NOT NULL DEFAULT 0,
                    active_until BIGINT NOT NULL DEFAULT 0,
                    score_a      INT NOT NULL DEFAULT 0,
                    score_b      INT NOT NULL DEFAULT 0,
                    target_score INT NOT NULL DEFAULT 0,
                    PRIMARY KEY (faction_a, faction_b)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS trusted_ips (
                    uuid  VARCHAR(36) NOT NULL,
                    ip    VARCHAR(64) NOT NULL,
                    added BIGINT NOT NULL DEFAULT 0,
                    PRIMARY KEY (uuid, ip)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS login_ips (
                    uuid  VARCHAR(36) NOT NULL,
                    ip    VARCHAR(64) NOT NULL,
                    added BIGINT NOT NULL DEFAULT 0,
                    PRIMARY KEY (uuid, ip)
                """ + CI);
            st.execute("""
                CREATE TABLE IF NOT EXISTS login_prefs (
                    uuid          VARCHAR(36) PRIMARY KEY,
                    remember_ip   TINYINT NOT NULL DEFAULT 1,
                    ip_remembered TINYINT NOT NULL DEFAULT 0
                """ + CI);
        }
    }

    @Override
    public void execute(Runnable task) {
        try {
            executor.execute(task);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            task.run();
        }
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) executor.shutdownNow();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
        if (pool != null) pool.close();
    }

    // ---------------------------------------------------------------- accounts

    @Override
    public Account loadAccount(UUID uuid) {
        String sql = "SELECT name, password, discord_id, auto_login, registration_ip, last_ip, last_login "
                + "FROM accounts WHERE uuid = ?";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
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

    @Override
    public UUID lookupUuidByDiscordId(String discordId) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT uuid FROM accounts WHERE discord_id = ? LIMIT 1")) {
            ps.setString(1, discordId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? UUID.fromString(rs.getString("uuid")) : null;
            }
        } catch (SQLException e) {
            logger.severe("lookupUuidByDiscordId failed: " + e.getMessage());
            return null;
        }
    }

    @Override
    public UUID lookupUuidByName(String name) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT uuid FROM accounts WHERE name = ? LIMIT 1")) {
            ps.setString(1, name); // default collation is case-insensitive
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? UUID.fromString(rs.getString("uuid")) : null;
            }
        } catch (SQLException e) {
            logger.severe("lookupUuidByName failed: " + e.getMessage());
            return null;
        }
    }

    @Override
    public void saveAccount(Account a) {
        String sql = """
            INSERT INTO accounts (uuid, name, password, discord_id, auto_login, registration_ip, last_ip, last_login)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                name = VALUES(name), password = VALUES(password), discord_id = VALUES(discord_id),
                auto_login = VALUES(auto_login), last_ip = VALUES(last_ip), last_login = VALUES(last_login)""";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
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

    @Override
    public void deleteAccount(UUID uuid) {
        String u = uuid.toString();
        try (Connection c = pool.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement a = c.prepareStatement("DELETE FROM login_attempts WHERE uuid = ?");
                 PreparedStatement s = c.prepareStatement("DELETE FROM sessions WHERE uuid = ?");
                 PreparedStatement h = c.prepareStatement("DELETE FROM homes WHERE uuid = ?");
                 PreparedStatement p = c.prepareStatement("DELETE FROM chat_prefs WHERE uuid = ?");
                 PreparedStatement t = c.prepareStatement("DELETE FROM trusted_ips WHERE uuid = ?");
                 PreparedStatement li = c.prepareStatement("DELETE FROM login_ips WHERE uuid = ?");
                 PreparedStatement lp = c.prepareStatement("DELETE FROM login_prefs WHERE uuid = ?");
                 PreparedStatement m = c.prepareStatement("DELETE FROM faction_members WHERE uuid = ?");
                 PreparedStatement ac = c.prepareStatement("DELETE FROM accounts WHERE uuid = ?")) {
                for (PreparedStatement ps : new PreparedStatement[]{a, s, h, p, t, li, lp, m, ac}) {
                    ps.setString(1, u);
                    ps.executeUpdate();
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            logger.severe("deleteAccount(" + uuid + ") failed: " + e.getMessage());
        }
    }

    /**
     * Reassigns every SQL row keyed to {@code from} so it belongs to {@code to}, in a single transaction on
     * one pooled connection (source-wins on collision). See {@link Storage#transferPlayer}. The self-referential
     * "drop clashing destination rows" deletes wrap their subquery in a derived table so MySQL does not reject
     * them with error 1093 (can't reference the target table of a DELETE in its own subquery).
     */
    @Override
    public Map<String, Integer> transferPlayer(UUID from, UUID to, String toName) {
        Map<String, Integer> moved = new LinkedHashMap<>();
        if (from.equals(to)) return moved; // no-op guard: a self-transfer would delete the account it is "moving"
        String f = from.toString(), t = to.toString();
        try (Connection c = pool.getConnection()) {
            c.setAutoCommit(false);
            try {
                for (String tbl : new String[]{"login_attempts", "sessions", "trusted_ips", "login_ips"}) {
                    transferExec(c, "DELETE FROM " + tbl + " WHERE uuid = ? AND ip IN (SELECT z.ip FROM (SELECT ip FROM " + tbl + " WHERE uuid = ?) z)", t, f);
                    moved.put(tbl, transferExec(c, "UPDATE " + tbl + " SET uuid = ? WHERE uuid = ?", t, f));
                }
                transferExec(c, "DELETE FROM homes WHERE uuid = ? AND name IN (SELECT z.name FROM (SELECT name FROM homes WHERE uuid = ?) z)", t, f);
                moved.put("homes", transferExec(c, "UPDATE homes SET uuid = ? WHERE uuid = ?", t, f));
                // Only drop the destination row when the SOURCE actually has one to replace it (source-wins);
                // otherwise preserve the destination's — an unconditional delete would be pure data loss.
                for (String tbl : new String[]{"chat_prefs", "login_prefs", "faction_members"}) {
                    if (rowExists(c, tbl, f)) transferExec(c, "DELETE FROM " + tbl + " WHERE uuid = ?", t);
                    moved.put(tbl, transferExec(c, "UPDATE " + tbl + " SET uuid = ? WHERE uuid = ?", t, f));
                }
                if (rowExists(c, "accounts", f)) transferExec(c, "DELETE FROM accounts WHERE uuid = ?", t);
                moved.put("accounts", transferExec(c, "UPDATE accounts SET uuid = ?, name = ? WHERE uuid = ?", t, toName, f));
                moved.put("factions(leader)", transferExec(c, "UPDATE factions SET leader = ? WHERE leader = ?", t, f));
                c.commit();
                return moved;
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new DbAdmin.DbAdminException("Transfer failed: " + e.getMessage(), e);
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
     *  destination row. */
    private static boolean rowExists(Connection c, String table, String uuid) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM " + table + " WHERE uuid = ? LIMIT 1")) {
            ps.setString(1, uuid);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** MySQL/MariaDB has no single-file snapshot here — the SQL transfer is still atomic, but there is no DB
     *  rollback file (unlike SQLite's {@code VACUUM INTO}). Returns false so the caller can surface that. */
    @Override
    public boolean backupTo(java.io.File target) {
        return false;
    }

    // ---------------------------------------------------- login throttle

    @Override
    public long loginLockedUntil(UUID uuid, String ip, long now) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT locked_until FROM login_attempts WHERE uuid = ? AND ip = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip == null ? "" : ip);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return 0L;
                long until = rs.getLong("locked_until");
                return until > now ? until : 0L;
            }
        } catch (SQLException e) {
            logger.severe("loginLockedUntil failed: " + e.getMessage());
            return 0L;
        }
    }

    @Override
    public LoginThrottle recordFailedLogin(UUID uuid, String ip, long now, long windowMillis,
                                           int threshold, long baseLockoutMillis, long maxLockoutMillis, boolean backoff) {
        String key = uuid.toString();
        String ipv = ip == null ? "" : ip;
        // Read-modify-write the (uuid, ip) row atomically: one connection, one transaction, the SELECT
        // taking a row lock (FOR UPDATE) so concurrent failed logins for the same account+IP can't each
        // read a stale count and let extra guesses slip past the lockout.
        try (Connection c = pool.getConnection()) {
            c.setAutoCommit(false);
            try {
                int failCount = 0;
                long windowStart = now;
                long existingLock = 0L;
                int lockoutCount = 0;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT fail_count, window_start, locked_until, lockout_count FROM login_attempts WHERE uuid = ? AND ip = ? FOR UPDATE")) {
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
                }
                if (existingLock > now) {
                    c.commit();
                    return new LoginThrottle(true, existingLock, 0);
                }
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
                    long duration = backoff
                            ? Math.min(maxLockoutMillis, baseLockoutMillis * (1L << Math.min(lockoutCount - 1, 20)))
                            : baseLockoutMillis;
                    lockedUntil = now + duration;
                    locked = true;
                    remaining = 0;
                    failCount = 0;
                    windowStart = now;
                } else {
                    remaining = threshold - failCount;
                }

                try (PreparedStatement ps = c.prepareStatement("""
                        INSERT INTO login_attempts (uuid, ip, fail_count, window_start, locked_until, lockout_count)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON DUPLICATE KEY UPDATE
                            fail_count = VALUES(fail_count), window_start = VALUES(window_start),
                            locked_until = VALUES(locked_until), lockout_count = VALUES(lockout_count)""")) {
                    ps.setString(1, key);
                    ps.setString(2, ipv);
                    ps.setInt(3, failCount);
                    ps.setLong(4, windowStart);
                    ps.setLong(5, lockedUntil);
                    ps.setInt(6, lockoutCount);
                    ps.executeUpdate();
                }
                c.commit();
                return new LoginThrottle(locked, lockedUntil, remaining);
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            logger.severe("recordFailedLogin failed: " + e.getMessage());
            return new LoginThrottle(false, 0L, Math.max(0, threshold - 1));
        }
    }

    @Override
    public void clearLoginAttempts(UUID uuid) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM login_attempts WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("clearLoginAttempts failed: " + e.getMessage());
        }
    }

    @Override
    public int clearLoginAttemptsByIp(String ip) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM login_attempts WHERE ip = ?")) {
            ps.setString(1, ip);
            return ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("clearLoginAttemptsByIp failed: " + e.getMessage());
            return 0;
        }
    }

    // ---------------------------------------------------- sessions

    @Override
    public void saveSession(UUID uuid, String ip, long created, long expires) {
        String sql = """
            INSERT INTO sessions (uuid, ip, created, expires, revoked) VALUES (?, ?, ?, ?, 0)
            ON DUPLICATE KEY UPDATE created = VALUES(created), expires = VALUES(expires), revoked = 0""";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip == null ? "" : ip);
            ps.setLong(3, created);
            ps.setLong(4, expires);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveSession failed: " + e.getMessage());
        }
    }

    @Override
    public boolean sessionValid(UUID uuid, String ip, long now) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT expires, revoked FROM sessions WHERE uuid = ? AND ip = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip == null ? "" : ip);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return false;
                return rs.getInt("revoked") == 0 && rs.getLong("expires") > now;
            }
        } catch (SQLException e) {
            logger.severe("sessionValid failed: " + e.getMessage());
            return false;
        }
    }

    @Override
    public void revokeSessions(UUID uuid) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE sessions SET revoked = 1 WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("revokeSessions failed: " + e.getMessage());
        }
    }

    // ---------------------------------------------------- audit

    @Override
    public void insertAudit(long ts, String actor, String ip, String action, String target, String detail) {
        String sql = "INSERT INTO audit_log (ts, actor, ip, action, target, detail) VALUES (?, ?, ?, ?, ?, ?)";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, ts);
            ps.setString(2, actor);
            ps.setString(3, ip);
            ps.setString(4, action);
            ps.setString(5, target);
            ps.setString(6, detail);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("insertAudit failed: " + e.getMessage());
        }
    }

    @Override
    public List<AuditEntry> recentAudit(String target, int limit) {
        List<AuditEntry> out = new ArrayList<>();
        String sql = target == null
                ? "SELECT ts, actor, ip, action, target, detail FROM audit_log ORDER BY id DESC LIMIT ?"
                : "SELECT ts, actor, ip, action, target, detail FROM audit_log WHERE target = ? ORDER BY id DESC LIMIT ?";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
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
            logger.severe("recentAudit failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public List<String> namesWithLastIp(String ip) {
        List<String> out = new ArrayList<>();
        if (ip == null || ip.isBlank()) return out;
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT name FROM accounts WHERE last_ip = ?")) {
            ps.setString(1, ip);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString("name"));
            }
        } catch (SQLException e) {
            logger.severe("namesWithLastIp failed: " + e.getMessage());
        }
        return out;
    }

    // ---------------------------------------------------- chat prefs

    @Override
    public ChatPrefs loadChatPrefs(UUID uuid) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT tag, color FROM chat_prefs WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return ChatPrefs.EMPTY;
                return new ChatPrefs(rs.getString("tag"), rs.getString("color"));
            }
        } catch (SQLException e) {
            logger.severe("loadChatPrefs failed: " + e.getMessage());
            return ChatPrefs.EMPTY;
        }
    }

    @Override
    public void saveChatPrefs(UUID uuid, ChatPrefs prefs) {
        String sql = """
            INSERT INTO chat_prefs (uuid, tag, color) VALUES (?, ?, ?)
            ON DUPLICATE KEY UPDATE tag = VALUES(tag), color = VALUES(color)""";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, prefs.tag());
            ps.setString(3, prefs.color());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveChatPrefs failed: " + e.getMessage());
        }
    }

    // ---------------------------------------------------- homes

    @Override
    public Map<String, Home> loadHomes(UUID uuid) {
        Map<String, Home> homes = new LinkedHashMap<>();
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT name, world, x, y, z, yaw, pitch FROM homes WHERE uuid = ? ORDER BY name")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Home h = new Home(rs.getString("name"), rs.getString("world"),
                            rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"),
                            rs.getFloat("yaw"), rs.getFloat("pitch"));
                    homes.put(h.name().toLowerCase(java.util.Locale.ROOT), h);
                }
            }
        } catch (SQLException e) {
            logger.severe("loadHomes failed: " + e.getMessage());
        }
        return homes;
    }

    @Override
    public void saveHome(UUID uuid, Home h) {
        String sql = """
            INSERT INTO homes (uuid, name, world, x, y, z, yaw, pitch) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE world = VALUES(world), x = VALUES(x), y = VALUES(y), z = VALUES(z),
                yaw = VALUES(yaw), pitch = VALUES(pitch)""";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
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
            logger.severe("saveHome failed: " + e.getMessage());
        }
    }

    @Override
    public void deleteHome(UUID uuid, String name) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM homes WHERE uuid = ? AND name = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, name);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("deleteHome failed: " + e.getMessage());
        }
    }

    // ---------------------------------------------------- warps

    @Override
    public Map<String, Warp> loadWarps() {
        Map<String, Warp> warps = new LinkedHashMap<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT name, world, x, y, z, yaw, pitch, created_by, restricted FROM warps ORDER BY name")) {
            while (rs.next()) {
                Warp w = new Warp(rs.getString("name"), rs.getString("world"),
                        rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"),
                        rs.getFloat("yaw"), rs.getFloat("pitch"),
                        rs.getString("created_by"), rs.getInt("restricted") != 0);
                warps.put(w.name().toLowerCase(java.util.Locale.ROOT), w);
            }
        } catch (SQLException e) {
            logger.severe("loadWarps failed: " + e.getMessage());
        }
        return warps;
    }

    @Override
    public void saveWarp(Warp w) {
        String sql = """
            INSERT INTO warps (name, world, x, y, z, yaw, pitch, created_by, restricted)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE world = VALUES(world), x = VALUES(x), y = VALUES(y), z = VALUES(z),
                yaw = VALUES(yaw), pitch = VALUES(pitch), created_by = VALUES(created_by), restricted = VALUES(restricted)""";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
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
            logger.severe("saveWarp failed: " + e.getMessage());
        }
    }

    @Override
    public void deleteWarp(String name) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM warps WHERE name = ?")) {
            ps.setString(1, name);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("deleteWarp failed: " + e.getMessage());
        }
    }

    // ---------------------------------------------------- factions

    @Override
    public List<FactionRow> loadFactions() {
        List<FactionRow> out = new ArrayList<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT name, tag, color, leader, created, bold, italic FROM factions ORDER BY name")) {
            while (rs.next()) {
                out.add(new FactionRow(rs.getString("name"), rs.getString("tag"), rs.getString("color"),
                        rs.getString("leader"), rs.getLong("created"),
                        rs.getInt("bold") != 0, rs.getInt("italic") != 0));
            }
        } catch (SQLException e) {
            logger.severe("loadFactions failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public Map<UUID, String> loadFactionMembers() {
        Map<UUID, String> out = new java.util.HashMap<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, faction FROM faction_members")) {
            while (rs.next()) {
                try {
                    out.put(UUID.fromString(rs.getString("uuid")), rs.getString("faction"));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (SQLException e) {
            logger.severe("loadFactionMembers failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public List<RelationRow> loadFactionRelations() {
        List<RelationRow> out = new ArrayList<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT faction, other, relation FROM faction_relations")) {
            while (rs.next()) {
                out.add(new RelationRow(rs.getString("faction"), rs.getString("other"), rs.getString("relation")));
            }
        } catch (SQLException e) {
            logger.severe("loadFactionRelations failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public void saveFaction(FactionRow r) {
        String sql = """
            INSERT INTO factions (name, tag, color, leader, created, bold, italic) VALUES (?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE tag = VALUES(tag), color = VALUES(color), leader = VALUES(leader),
                bold = VALUES(bold), italic = VALUES(italic)""";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, r.name());
            ps.setString(2, r.tag());
            ps.setString(3, r.color());
            ps.setString(4, r.leader());
            ps.setLong(5, r.created());
            ps.setInt(6, r.bold() ? 1 : 0);
            ps.setInt(7, r.italic() ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveFaction failed: " + e.getMessage());
        }
    }

    @Override
    public void deleteFaction(String name) {
        try (Connection c = pool.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement f = c.prepareStatement("DELETE FROM factions WHERE name = ?");
                 PreparedStatement m = c.prepareStatement("DELETE FROM faction_members WHERE faction = ?");
                 PreparedStatement ec = c.prepareStatement("DELETE FROM faction_echest WHERE faction = ?");
                 PreparedStatement ro = c.prepareStatement("DELETE FROM faction_roles WHERE faction = ?");
                 PreparedStatement hi = c.prepareStatement("DELETE FROM faction_history WHERE faction = ?");
                 PreparedStatement wr = c.prepareStatement("DELETE FROM faction_wars WHERE faction_a = ? OR faction_b = ?");
                 PreparedStatement r = c.prepareStatement("DELETE FROM faction_relations WHERE faction = ? OR other = ?")) {
                f.setString(1, name); f.executeUpdate();
                m.setString(1, name); m.executeUpdate();
                ec.setString(1, name); ec.executeUpdate();
                ro.setString(1, name); ro.executeUpdate();
                hi.setString(1, name); hi.executeUpdate();
                wr.setString(1, name); wr.setString(2, name); wr.executeUpdate();
                r.setString(1, name); r.setString(2, name); r.executeUpdate();
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            logger.severe("deleteFaction failed: " + e.getMessage());
        }
    }

    @Override
    public void setFactionMember(UUID uuid, String factionName) {
        String sql = "INSERT INTO faction_members (uuid, faction) VALUES (?, ?) "
                + "ON DUPLICATE KEY UPDATE faction = VALUES(faction)";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, factionName);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("setFactionMember failed: " + e.getMessage());
        }
    }

    @Override
    public void removeFactionMember(UUID uuid) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM faction_members WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("removeFactionMember failed: " + e.getMessage());
        }
    }

    @Override
    public void setFactionRelation(String faction, String other, String relation) {
        String sql = "INSERT INTO faction_relations (faction, other, relation) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE relation = VALUES(relation)";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, faction);
            ps.setString(2, other);
            ps.setString(3, relation);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("setFactionRelation failed: " + e.getMessage());
        }
    }

    @Override
    public void clearFactionRelation(String faction, String other) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM faction_relations WHERE faction = ? AND other = ?")) {
            ps.setString(1, faction);
            ps.setString(2, other);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("clearFactionRelation failed: " + e.getMessage());
        }
    }

    // ---------------------------------------------------- faction history

    @Override
    public void addFactionHistory(String faction, long ts, String type, String actor, String detail) {
        String sql = "INSERT INTO faction_history (faction, ts, type, actor, detail) VALUES (?, ?, ?, ?, ?)";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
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
    public List<FactionHistoryRow> loadFactionHistory(String faction, int limit) {
        List<FactionHistoryRow> out = new ArrayList<>();
        String sql = "SELECT id, faction, ts, type, actor, detail FROM faction_history "
                + "WHERE faction = ? ORDER BY id DESC LIMIT ?";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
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

    // ---------------------------------------------------- faction wars

    @Override
    public List<WarRow> loadWars() {
        List<WarRow> out = new ArrayList<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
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
    public void saveWar(WarRow r) {
        String sql = """
            INSERT INTO faction_wars (faction_a, faction_b, state, objective, prep_until, active_until,
                score_a, score_b, target_score) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE state = VALUES(state), objective = VALUES(objective),
                prep_until = VALUES(prep_until), active_until = VALUES(active_until),
                score_a = VALUES(score_a), score_b = VALUES(score_b), target_score = VALUES(target_score)""";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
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
    public void deleteWar(String factionA, String factionB) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM faction_wars WHERE faction_a = ? AND faction_b = ?")) {
            ps.setString(1, factionA);
            ps.setString(2, factionB);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("deleteWar failed: " + e.getMessage());
        }
    }

    // ---------------------------------------------------- faction roles (RBAC)

    @Override
    public List<FactionRoleRow> loadFactionRoles() {
        List<FactionRoleRow> out = new ArrayList<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT faction, name, `rank`, perms FROM faction_roles")) {
            while (rs.next()) {
                out.add(new FactionRoleRow(rs.getString("faction"), rs.getString("name"),
                        rs.getInt("rank"), rs.getInt("perms")));
            }
        } catch (SQLException e) {
            logger.severe("loadFactionRoles failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public Map<UUID, String> loadFactionMemberRoles() {
        Map<UUID, String> out = new java.util.HashMap<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, role FROM faction_members WHERE role IS NOT NULL")) {
            while (rs.next()) {
                try {
                    out.put(UUID.fromString(rs.getString("uuid")), rs.getString("role"));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (SQLException e) {
            logger.severe("loadFactionMemberRoles failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public void saveFactionRole(FactionRoleRow r) {
        String sql = "INSERT INTO faction_roles (faction, name, `rank`, perms) VALUES (?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE `rank` = VALUES(`rank`), perms = VALUES(perms)";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, r.faction());
            ps.setString(2, r.name());
            ps.setInt(3, r.rank());
            ps.setInt(4, r.perms());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveFactionRole failed: " + e.getMessage());
        }
    }

    @Override
    public void deleteFactionRole(String faction, String name) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM faction_roles WHERE faction = ? AND name = ?")) {
            ps.setString(1, faction);
            ps.setString(2, name);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("deleteFactionRole failed: " + e.getMessage());
        }
    }

    @Override
    public void setFactionMemberRole(UUID uuid, String role) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE faction_members SET role = ? WHERE uuid = ?")) {
            ps.setString(1, role);
            ps.setString(2, uuid.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("setFactionMemberRole failed: " + e.getMessage());
        }
    }

    // ---------------------------------------------------- faction ender chest

    @Override
    public String loadFactionEchest(String name) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT data FROM faction_echest WHERE faction = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString("data") : null;
            }
        } catch (SQLException e) {
            logger.severe("loadFactionEchest failed: " + e.getMessage());
            return null;
        }
    }

    @Override
    public void saveFactionEchest(String name, String data) {
        String sql = "INSERT INTO faction_echest (faction, data, updated) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE data = VALUES(data), updated = VALUES(updated)";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setString(2, data);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveFactionEchest failed: " + e.getMessage());
        }
    }

    @Override
    public Map<String, String> allFactionEchests() {
        Map<String, String> out = new java.util.HashMap<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT faction, data FROM faction_echest")) {
            while (rs.next()) out.put(rs.getString("faction"), rs.getString("data"));
        } catch (SQLException e) {
            logger.severe("allFactionEchests failed: " + e.getMessage());
        }
        return out;
    }

    // ---------------------------------------------------- trusted IPs (P2-6)

    @Override
    public boolean isTrustedIp(UUID uuid, String ip) {
        if (ip == null || ip.isBlank()) return false;
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT 1 FROM trusted_ips WHERE uuid = ? AND ip = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            logger.severe("isTrustedIp failed: " + e.getMessage());
            return false;
        }
    }

    @Override
    public void addTrustedIp(UUID uuid, String ip) {
        if (ip == null || ip.isBlank()) return;
        String sql = "INSERT INTO trusted_ips (uuid, ip, added) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE added = added";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("addTrustedIp failed: " + e.getMessage());
        }
    }

    // ---------------------------------------------------- IP-based auto-login

    @Override
    public boolean isLoginIp(UUID uuid, String ip) {
        if (ip == null || ip.isBlank()) return false;
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT 1 FROM login_ips WHERE uuid = ? AND ip = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            logger.severe("isLoginIp failed: " + e.getMessage());
            return false;
        }
    }

    @Override
    public List<String> listLoginIps(UUID uuid) {
        List<String> out = new ArrayList<>();
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT ip FROM login_ips WHERE uuid = ? ORDER BY added")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString("ip"));
            }
        } catch (SQLException e) {
            logger.severe("listLoginIps failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public void addLoginIp(UUID uuid, String ip) {
        if (ip == null || ip.isBlank()) return;
        String sql = "INSERT INTO login_ips (uuid, ip, added) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE added = added";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("addLoginIp failed: " + e.getMessage());
        }
    }

    @Override
    public boolean removeLoginIp(UUID uuid, String ip) {
        if (ip == null || ip.isBlank()) return false;
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM login_ips WHERE uuid = ? AND ip = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            logger.severe("removeLoginIp failed: " + e.getMessage());
            return false;
        }
    }

    @Override
    public LoginPrefs loadLoginPrefs(UUID uuid) {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT remember_ip, ip_remembered FROM login_prefs WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return LoginPrefs.DEFAULT;
                return new LoginPrefs(rs.getInt("remember_ip") != 0, rs.getInt("ip_remembered") != 0);
            }
        } catch (SQLException e) {
            logger.severe("loadLoginPrefs failed: " + e.getMessage());
            return LoginPrefs.DEFAULT;
        }
    }

    @Override
    public void saveLoginPrefs(UUID uuid, boolean rememberIp, boolean ipInitialized) {
        String sql = "INSERT INTO login_prefs (uuid, remember_ip, ip_remembered) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE remember_ip = VALUES(remember_ip), ip_remembered = VALUES(ip_remembered)";
        try (Connection c = pool.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setInt(2, rememberIp ? 1 : 0);
            ps.setInt(3, ipInitialized ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.severe("saveLoginPrefs failed: " + e.getMessage());
        }
    }

    // ---------------------------------------------------- bulk export (migration)

    @Override
    public List<Account> allAccounts() {
        List<Account> out = new ArrayList<>();
        String sql = "SELECT uuid, name, password, discord_id, auto_login, registration_ip, last_ip, last_login FROM accounts";
        try (Connection c = pool.getConnection(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                try {
                    out.add(new Account(UUID.fromString(rs.getString("uuid")), rs.getString("name"),
                            rs.getString("password"), rs.getString("discord_id"), rs.getInt("auto_login") != 0,
                            rs.getString("registration_ip"), rs.getString("last_ip"), rs.getLong("last_login")));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (SQLException e) {
            logger.severe("allAccounts failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public Map<UUID, Map<String, Home>> allHomes() {
        Map<UUID, Map<String, Home>> out = new java.util.HashMap<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, name, world, x, y, z, yaw, pitch FROM homes")) {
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
                out.computeIfAbsent(uuid, k -> new LinkedHashMap<>()).put(h.name().toLowerCase(java.util.Locale.ROOT), h);
            }
        } catch (SQLException e) {
            logger.severe("allHomes failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public Map<UUID, ChatPrefs> allChatPrefs() {
        Map<UUID, ChatPrefs> out = new java.util.HashMap<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, tag, color FROM chat_prefs")) {
            while (rs.next()) {
                try {
                    out.put(UUID.fromString(rs.getString("uuid")),
                            new ChatPrefs(rs.getString("tag"), rs.getString("color")));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (SQLException e) {
            logger.severe("allChatPrefs failed: " + e.getMessage());
        }
        return out;
    }

    @Override
    public List<String[]> allTrustedIps() {
        List<String[]> out = new ArrayList<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, ip FROM trusted_ips")) {
            while (rs.next()) out.add(new String[]{rs.getString("uuid"), rs.getString("ip")});
        } catch (SQLException e) {
            logger.severe("allTrustedIps failed: " + e.getMessage());
        }
        return out;
    }

    // ---- admin DB browser (web dashboard) — a pooled connection per call; DbAdmin validates + parameterises ----

    @Override
    public List<String> adminTables() {
        try (Connection c = pool.getConnection()) {
            return DbAdmin.tables(c);
        } catch (SQLException e) {
            throw new DbAdmin.DbAdminException("Could not list tables: " + e.getMessage(), e);
        }
    }

    @Override
    public List<DbAdmin.Column> adminColumns(String table) {
        try (Connection c = pool.getConnection()) {
            return DbAdmin.columns(c, table);
        } catch (SQLException e) {
            throw new DbAdmin.DbAdminException("Could not read columns: " + e.getMessage(), e);
        }
    }

    @Override
    public DbAdmin.Page adminSelect(String table, String search, Map<String, String> equals, int limit, int offset) {
        try (Connection c = pool.getConnection()) {
            return DbAdmin.select(c, table, search, equals, limit, offset);
        } catch (SQLException e) {
            throw new DbAdmin.DbAdminException("Query failed: " + e.getMessage(), e);
        }
    }

    @Override
    public int adminUpdate(String table, Map<String, String> where, Map<String, String> set) {
        try (Connection c = pool.getConnection()) {
            return DbAdmin.update(c, table, where, set);
        } catch (SQLException e) {
            throw new DbAdmin.DbAdminException("Update failed: " + e.getMessage(), e);
        }
    }

    @Override
    public int adminDelete(String table, Map<String, String> where) {
        try (Connection c = pool.getConnection()) {
            return DbAdmin.delete(c, table, where);
        } catch (SQLException e) {
            throw new DbAdmin.DbAdminException("Delete failed: " + e.getMessage(), e);
        }
    }
}
