package com.tricore.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real (temp-file SQLite) integration test for {@link SqliteStorage#transferPlayer} — the atomic, source-wins,
 * move-and-clear core of the dashboard player-transfer feature. The sqlite-jdbc driver is on the test classpath
 * (build.gradle testImplementation extends compileOnly). No Bukkit is touched.
 */
class PlayerTransferSqlTest {

    private SqliteStorage db;
    private final UUID A = UUID.randomUUID(); // source
    private final UUID B = UUID.randomUUID(); // destination

    private SqliteStorage open(Path dir) throws Exception {
        SqliteStorage s = new SqliteStorage(dir.toFile(), Logger.getLogger("test"));
        s.connect();
        return s;
    }

    @AfterEach
    void tearDown() {
        if (db != null) db.close();
    }

    @Test
    void transferMovesSourceData_sourceWinsOnCollision_andClearsSource(@TempDir Path dir) throws Exception {
        db = open(dir);

        // --- source (A) data ---
        db.saveAccount(new Account(A, "OldName", "passA", "discordA", true, "10.0.0.1", "10.0.0.9", 111L));
        db.saveHome(A, new Home("base", "worldA", 1, 64, 1, 0, 0));   // collides with B's "base"
        db.saveHome(A, new Home("mine", "worldA", 2, 64, 2, 0, 0));   // A-only
        db.saveChatPrefs(A, new ChatPrefs("king", "gold"));
        db.setFactionMember(A, "Wolves");
        db.saveFaction(new FactionRow("Wolves", "WLV", "gray", A.toString(), 5L, false, false));
        db.addLoginIp(A, "10.0.0.9");
        db.saveLoginPrefs(A, true, true);

        // --- destination (B) pre-existing data ---
        db.saveAccount(new Account(B, "NewName", "passB", null, false, "20.0.0.1", "20.0.0.2", 222L));
        db.saveHome(B, new Home("base", "worldB", 9, 64, 9, 0, 0));   // will be OVERWRITTEN by A's "base"
        db.saveHome(B, new Home("shop", "worldB", 8, 64, 8, 0, 0));   // B-only, must survive

        Map<String, Integer> moved = db.transferPlayer(A, B, "NewName");

        // --- accounts: A's row re-keyed onto B under the destination name; A gone ---
        assertNull(db.loadAccount(A), "source account cleared");
        Account b = db.loadAccount(B);
        assertNotNull(b, "destination account present");
        assertEquals("NewName", b.name(), "moved account reads under the destination name");
        assertEquals("passA", b.passwordHash(), "source-wins: destination inherits the source's credentials");
        assertEquals("discordA", b.discordId(), "source's linked discord came across");
        assertEquals(1, moved.get("accounts"));

        // --- homes: source-wins on 'base', A-only moved, B-only kept ---
        Map<String, Home> homesB = db.loadHomes(B);
        assertEquals(3, homesB.size(), "A's base+mine merged with B's surviving shop");
        assertEquals("worldA", homesB.get("base").world(), "source-wins: A's base overwrote B's base");
        assertTrue(homesB.containsKey("mine"), "A-only home moved");
        assertTrue(homesB.containsKey("shop"), "non-colliding destination home preserved");
        assertTrue(db.loadHomes(A).isEmpty(), "source homes cleared");
        assertEquals(2, moved.get("homes"), "two source homes moved");

        // --- chat prefs (uuid PK): moved, source cleared ---
        assertEquals("king", db.loadChatPrefs(B).tag());
        assertEquals(ChatPrefs.EMPTY, db.loadChatPrefs(A));

        // --- faction membership + leadership followed the UUID ---
        Map<UUID, String> members = db.loadFactionMembers();
        assertEquals("Wolves", members.get(B), "membership moved to B");
        assertFalse(members.containsKey(A), "source membership cleared");
        FactionRow wolves = db.loadFactions().stream().filter(f -> f.name().equalsIgnoreCase("Wolves")).findFirst().orElseThrow();
        assertEquals(B.toString(), wolves.leader(), "faction leadership repointed to B");

        // --- login IPs moved ---
        assertTrue(db.isLoginIp(B, "10.0.0.9"), "login IP moved to B");
        assertTrue(db.listLoginIps(A).isEmpty(), "source login IPs cleared");
    }

    @Test
    void sourceWithoutRowDoesNotWipeDestinationData(@TempDir Path dir) throws Exception {
        // Regression for the HIGH review finding: an unconditional destination delete wiped the destination's own
        // account/chat/faction rows when the source had none. Source-wins must PRESERVE unmatched destination rows.
        db = open(dir);
        db.saveAccount(new Account(B, "Dest", "pwB", null, false, "2.2.2.2", "2.2.2.2", 9L));
        db.saveChatPrefs(B, new ChatPrefs("vip", "aqua"));
        db.setFactionMember(B, "Bears");
        db.saveHome(A, new Home("camp", "w", 0, 0, 0, 0, 0)); // source has ONLY a home — no account/chat/faction

        db.transferPlayer(A, B, "Dest");

        assertNotNull(db.loadAccount(B), "destination account NOT wiped when the source had none");
        assertEquals("pwB", db.loadAccount(B).passwordHash(), "destination account left untouched");
        assertEquals("vip", db.loadChatPrefs(B).tag(), "destination chat prefs preserved");
        assertEquals("Bears", db.loadFactionMembers().get(B), "destination faction membership preserved");
        assertEquals(1, db.loadHomes(B).size(), "source home still moved to destination");
        assertTrue(db.loadHomes(A).isEmpty(), "source cleared");
    }

    @Test
    void selfTransferIsAGuardedNoOp(@TempDir Path dir) throws Exception {
        db = open(dir);
        db.saveAccount(new Account(A, "Self", "pw", null, false, "1.1.1.1", "1.1.1.1", 1L));
        db.saveHome(A, new Home("h", "w", 0, 0, 0, 0, 0));

        Map<String, Integer> moved = db.transferPlayer(A, A, "Self");

        assertTrue(moved.isEmpty(), "self-transfer is a guarded no-op");
        assertNotNull(db.loadAccount(A), "self-transfer must not delete the account");
        assertEquals(1, db.loadHomes(A).size(), "self-transfer must not wipe homes");
    }

    @Test
    void backupToWritesAConsistentSnapshotFile(@TempDir Path dir) throws Exception {
        db = open(dir);
        db.saveAccount(new Account(A, "Snap", "pw", null, false, "1.1.1.1", "1.1.1.1", 1L));
        java.io.File snap = dir.resolve("snapshot.db").toFile();
        assertTrue(db.backupTo(snap), "SQLite backup reports success");
        assertTrue(snap.isFile() && snap.length() > 0, "a non-empty snapshot file is written");
    }

    @Test
    void transferWithEmptyDestinationJustMovesEverything(@TempDir Path dir) throws Exception {
        db = open(dir);
        db.saveAccount(new Account(A, "Solo", "pw", null, false, "1.1.1.1", "1.1.1.1", 1L));
        db.saveHome(A, new Home("h", "w", 0, 0, 0, 0, 0));

        db.transferPlayer(A, B, "Fresh");

        assertNull(db.loadAccount(A));
        Account b = db.loadAccount(B);
        assertNotNull(b);
        assertEquals("Fresh", b.name());
        assertEquals(1, db.loadHomes(B).size());
        assertTrue(db.loadHomes(A).isEmpty());
    }
}
