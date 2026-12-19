package com.tricore.storage;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persistence abstraction (P5-1). {@link SqliteStorage} is the default implementation; {@link MySqlStorage}
 * is selected by {@code storage.type: mysql}. Both own a single-thread executor exposed via
 * {@link #execute(Runnable)} for off-main DB work, and {@link #close()} drains it before releasing the
 * backend — fixing the shutdown race where queued writes ran after the connection closed.
 */
public interface Storage {

    void connect() throws SQLException;

    /** Runs a DB task on the storage's own single-thread executor (FIFO; drained on {@link #close()}). */
    void execute(Runnable task);

    void close();

    // ---- accounts ----
    Account loadAccount(UUID uuid);
    UUID lookupUuidByDiscordId(String discordId);
    UUID lookupUuidByName(String name);
    void saveAccount(Account account);
    void deleteAccount(UUID uuid);

    // ---- login throttle ----
    long loginLockedUntil(UUID uuid, String ip, long now);
    LoginThrottle recordFailedLogin(UUID uuid, String ip, long now, long windowMillis,
                                    int threshold, long baseLockoutMillis, long maxLockoutMillis, boolean backoff);
    void clearLoginAttempts(UUID uuid);
    int clearLoginAttemptsByIp(String ip);

    // ---- sessions ----
    void saveSession(UUID uuid, String ip, long created, long expires);
    boolean sessionValid(UUID uuid, String ip, long now);
    void revokeSessions(UUID uuid);

    // ---- audit ----
    void insertAudit(long ts, String actor, String ip, String action, String target, String detail);
    List<AuditEntry> recentAudit(String target, int limit);

    // ---- alt detection ----
    List<String> namesWithLastIp(String ip);

    // ---- chat prefs ----
    ChatPrefs loadChatPrefs(UUID uuid);
    void saveChatPrefs(UUID uuid, ChatPrefs prefs);

    // ---- homes ----
    Map<String, Home> loadHomes(UUID uuid);
    void saveHome(UUID uuid, Home home);
    void deleteHome(UUID uuid, String name);

    // ---- warps ----
    Map<String, Warp> loadWarps();
    void saveWarp(Warp warp);
    void deleteWarp(String name);

    // ---- factions (identity + relations) ----
    List<FactionRow> loadFactions();
    Map<UUID, String> loadFactionMembers();   // member UUID -> faction name
    List<RelationRow> loadFactionRelations();
    void saveFaction(FactionRow row);
    void deleteFaction(String name);          // cascades members + relations + ender chest for that faction
    void setFactionMember(UUID uuid, String factionName);
    void removeFactionMember(UUID uuid);
    void setFactionRelation(String faction, String other, String relation);
    void clearFactionRelation(String faction, String other);

    // ---- faction history log ----
    void addFactionHistory(String faction, long ts, String type, String actor, String detail);
    List<FactionHistoryRow> loadFactionHistory(String faction, int limit);

    // ---- faction wars (only PREP/ACTIVE are persisted) ----
    List<WarRow> loadWars();
    void saveWar(WarRow row);
    void deleteWar(String factionA, String factionB);

    // ---- faction roles (RBAC) ----
    List<FactionRoleRow> loadFactionRoles();
    Map<UUID, String> loadFactionMemberRoles();   // uuid -> custom role key (NULL rows = default Member, excluded)
    void saveFactionRole(FactionRoleRow row);
    void deleteFactionRole(String faction, String name);
    void setFactionMemberRole(UUID uuid, String role); // role == null clears to the default Member role

    // ---- faction ender chest (one shared inventory per faction; value is a base64 item blob) ----
    String loadFactionEchest(String name);
    void saveFactionEchest(String name, String data);
    Map<String, String> allFactionEchests();  // faction name -> base64 blob (startup + migration)

    // ---- trusted IPs (P2-6): a login from an untrusted IP forces Discord 2FA ----
    boolean isTrustedIp(UUID uuid, String ip);
    void addTrustedIp(UUID uuid, String ip);

    // ---- IP-based auto-login: remembered IPs auto-authenticate; a per-account toggle governs it ----
    boolean isLoginIp(UUID uuid, String ip);
    List<String> listLoginIps(UUID uuid);
    void addLoginIp(UUID uuid, String ip);
    boolean removeLoginIp(UUID uuid, String ip);   // true if a row was actually removed
    LoginPrefs loadLoginPrefs(UUID uuid);          // returns LoginPrefs.DEFAULT when no row exists
    void saveLoginPrefs(UUID uuid, boolean rememberIp, boolean ipInitialized);

    // ---- bulk export for the sqlite -> mysql migration (/tricore migrate mysql) ----
    List<Account> allAccounts();
    Map<UUID, Map<String, Home>> allHomes();
    Map<UUID, ChatPrefs> allChatPrefs();
    List<String[]> allTrustedIps();           // rows of {uuidString, ip}

    // ---- admin DB browser (web dashboard "Database" tab; identifier-validated + parameterised via DbAdmin) ----
    List<String> adminTables();
    List<DbAdmin.Column> adminColumns(String table);
    DbAdmin.Page adminSelect(String table, String search, Map<String, String> equals, int limit, int offset);
    int adminUpdate(String table, Map<String, String> where, Map<String, String> set);
    int adminDelete(String table, Map<String, String> where);

    // ---- player data transfer (web dashboard "Transfer" tab) ----
    /**
     * Reassigns every SQL row keyed to player {@code from} so it belongs to player {@code to}, in ONE
     * transaction. <b>Source wins</b> on a key collision: a destination row that would clash on a
     * primary/composite key is deleted first so the source's row survives, while non-clashing destination
     * rows are kept. The moved {@code accounts} row's {@code name} is set to {@code toName} so the
     * destination identity reads correctly. Name-keyed forensic logs ({@code audit_log},
     * {@code faction_history}) are intentionally left untouched — same as {@link #deleteAccount}.
     *
     * @return an ordered map of {@code table -> rows moved} (the UPDATE counts)
     * @throws DbAdmin.DbAdminException if anything fails; the transaction is rolled back so a failed
     *         transfer never half-moves a player.
     */
    Map<String, Integer> transferPlayer(UUID from, UUID to, String toName);

    /**
     * Write a consistent whole-database snapshot to {@code target} if the backend supports it (SQLite uses
     * {@code VACUUM INTO}, which is WAL-safe). Used as a rollback point before a destructive player-data transfer.
     *
     * @return true if a snapshot file was written; false if the backend has no file snapshot (e.g. MySQL)
     */
    boolean backupTo(java.io.File target);
}
