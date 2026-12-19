package com.tricore.transfer;

import com.tricore.TriCore;
import com.tricore.dungeon.DungeonModule;
import com.tricore.grave.GraveManager;
import com.tricore.monument.MonumentModule;
import com.tricore.storage.DbAdmin;
import com.tricore.storage.Storage;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

/**
 * Moves <b>all</b> of a player's data from one identity (username → UUID) to another — the engine behind the
 * dashboard "Transfer" tab. Player data is keyed by the immutable Mojang UUID (the {@code accounts} table is the
 * only username↔UUID map), so a "transfer from username A to username B" resolves both names to UUIDs and then
 * reassigns everything keyed to A's UUID over to B's UUID, <b>source-wins</b> on collision and clearing the source
 * (a true move).
 *
 * <p><b>What moves.</b> Ten SQL tables in one transaction ({@link Storage#transferPlayer}); the six file-backed
 * stores, each through its owning manager's in-memory state so a later save can't clobber the change (graves, the
 * dungeon RNG-meter, dungeon pending/active loot, monument relic activation, monument challenge progress); and the
 * vanilla <b>world data / items</b> — the player's {@code playerdata/<uuid>.dat} (inventory, ender chest, XP,
 * position, and the VeinMiner PDC it carries), {@code advancements} and {@code stats} files.
 *
 * <p><b>Safety.</b> The transfer refuses to run while <b>either</b> player is online (the world files can't be moved
 * safely, and online caches would overwrite the DB change on their relog). Before any write it snapshots everything
 * it will touch — the SQLite DB file, every affected {@code data/*.yml}, and the world files — into a timestamped
 * {@code plugins/TriCore/backups/transfer-…} folder, so a botched run is recoverable. The SQL move is atomic; the
 * cross-store steps that follow can't share one transaction, so each is best-effort and its outcome is reported.
 *
 * <p><b>Threading.</b> {@link #execute} mutates plugin manager state and world files and MUST run on the main
 * thread (the web layer hops to it). {@link #resolveExisting}/{@link #resolveTarget}/{@link #preview} only read the
 * DB + offline-player cache and are safe off the main thread (indeed the destination's last-resort name lookup can
 * block, so it should stay off the main thread).
 */
public final class PlayerTransferService {

    /** SQL tables with a {@code uuid} column that the transfer reassigns, in the order shown in the preview. */
    private static final String[] UUID_TABLES = {
            "accounts", "homes", "chat_prefs", "faction_members",
            "login_attempts", "sessions", "trusted_ips", "login_ips", "login_prefs"};

    private final TriCore plugin;
    private final Storage db;

    public PlayerTransferService(TriCore plugin, Storage db) {
        this.plugin = plugin;
        this.db = db;
    }

    // ------------------------------------------------------------------ identity resolution (off-main-safe)

    /** Resolve a <b>source</b> name to a UUID that actually has data — a registered account, or a player who has
     *  played before. Returns null if the name is unknown (nothing to transfer). */
    public UUID resolveExisting(String name) {
        if (name == null || name.isBlank()) return null;
        UUID u = db.lookupUuidByName(name.trim());
        if (u != null) return u;
        OfflinePlayer off = Bukkit.getOfflinePlayerIfCached(name.trim());
        if (off != null && (off.hasPlayedBefore() || off.isOnline())) return off.getUniqueId();
        return null;
    }

    /**
     * Resolve a <b>destination</b> name to its UUID. Requires a KNOWN identity (a registered account, or a player who
     * has played / is online here) — the same bar as {@link #resolveExisting}. We deliberately do NOT fall back to a
     * blocking Mojang / offline-UUID lookup: on an offline/cracked server that fabricates a deterministic offline UUID,
     * so a typo'd or never-joined destination would silently move the source's data onto a phantom account a griefer
     * could later claim by joining under that name. Returns null when the destination has never joined this server.
     */
    public UUID resolveTarget(String name) {
        return resolveExisting(name);
    }

    // ------------------------------------------------------------------ preview (read-only)

    /**
     * Read-only summary of what a transfer would do: resolved identities + online state, per-table row counts on
     * both sides, which optional modules (and thus file-backed stores) are in scope, which world files exist, and
     * whether the transfer can currently run. Never writes. Returns a JSON-shaped map ({@code ok:false,error} on a
     * bad request).
     */
    public Map<String, Object> preview(String fromName, String toName) {
        Map<String, Object> resp = new LinkedHashMap<>();
        if (fromName == null || fromName.isBlank() || toName == null || toName.isBlank()) {
            resp.put("ok", false);
            resp.put("error", "Enter both a source and a destination player name.");
            return resp;
        }
        UUID from = resolveExisting(fromName);
        if (from == null) {
            resp.put("ok", false);
            resp.put("error", "No player found for source '" + fromName.trim() + "' (no account and never played here).");
            return resp;
        }
        UUID to = resolveTarget(toName);
        if (to == null) {
            resp.put("ok", false);
            resp.put("error", "Could not resolve destination '" + toName.trim() + "'.");
            return resp;
        }

        boolean sameUuid = from.equals(to);
        boolean fromOnline = Bukkit.getOfflinePlayer(from).isOnline();
        boolean toOnline = Bukkit.getOfflinePlayer(to).isOnline();

        resp.put("ok", true);
        resp.put("from", identity(fromName.trim(), from, fromOnline));
        resp.put("to", identity(toName.trim(), to, toOnline));
        resp.put("sameUuid", sameUuid);

        // SQL per-table counts (source vs destination).
        List<Map<String, Object>> sql = new ArrayList<>();
        for (String table : UUID_TABLES) {
            long src = countRows(table, "uuid", from);
            long dst = countRows(table, "uuid", to);
            if (src == 0 && dst == 0) continue;
            sql.add(row(table, src, dst));
        }
        long ledSrc = countRows("factions", "leader", from);
        long ledDst = countRows("factions", "leader", to);
        if (ledSrc > 0 || ledDst > 0) sql.add(row("factions (leader)", ledSrc, ledDst));
        resp.put("sql", sql);

        // Optional file-backed modules (their data is in scope only when the module is enabled).
        Map<String, Object> modules = new LinkedHashMap<>();
        modules.put("graves", plugin.getGraveManager() != null);
        modules.put("dungeon", plugin.getDungeonModule() != null);
        modules.put("monument", plugin.getMonumentModule() != null);
        resp.put("modules", modules);

        // Vanilla world data / items presence.
        Map<String, Object> world = new LinkedHashMap<>();
        world.put("source", worldFilesPresent(from));
        world.put("destination", worldFilesPresent(to));
        resp.put("world", world);

        List<String> warnings = new ArrayList<>();
        if (sameUuid) warnings.add("Source and destination resolve to the SAME account — nothing to transfer.");
        if (fromOnline) warnings.add("Source player is ONLINE — they must be offline to transfer.");
        if (toOnline) warnings.add("Destination player is ONLINE — they must be offline to transfer.");
        if (sql.isEmpty() && !anyWorldFile(from)) {
            warnings.add("The source has no stored data in the scanned tables/files.");
        }
        resp.put("warnings", warnings);
        resp.put("canExecute", !sameUuid && !fromOnline && !toOnline);
        return resp;
    }

    // ------------------------------------------------------------------ execute (MAIN THREAD)

    /**
     * Perform the transfer. MUST be called on the main thread (mutates manager state + world files). Re-validates
     * the preconditions (distinct identities, both offline) since the preview is only advisory, snapshots every
     * store it will touch into a backup folder, runs the atomic SQL move, then the file-backed stores and the world
     * files. Returns a JSON-shaped report.
     *
     * @param from      resolved source UUID (see {@link #resolveExisting})
     * @param fromName  the source name as typed (for the report)
     * @param to        resolved destination UUID (see {@link #resolveTarget})
     * @param toName    the destination name as typed — becomes the moved account's {@code name}
     */
    public Map<String, Object> execute(UUID from, String fromName, UUID to, String toName) {
        Map<String, Object> resp = new LinkedHashMap<>();
        if (from == null || to == null) {
            return fail(resp, "Unresolved player identity.");
        }
        if (from.equals(to)) {
            return fail(resp, "Source and destination are the same account — nothing to transfer.");
        }
        String destName = toName == null ? "" : toName.trim();
        List<String> warnings = new ArrayList<>();

        // Online guard (authoritative on the main thread). Both must be offline.
        try {
            if (Boolean.TRUE.equals(onMain(() -> Bukkit.getPlayer(from) != null || Bukkit.getPlayer(to) != null))) {
                return fail(resp, "Both players must be OFFLINE to transfer (world data can't be moved for an online player).");
            }
        } catch (Exception e) {
            return fail(resp, "Could not verify online status: " + e.getMessage());
        }

        // Resolve the primary world folder once (all players' world data lives there).
        File worldFolder;
        try {
            worldFolder = onMain(this::worldFolder);
        } catch (Exception e) {
            worldFolder = null;
        }

        // 1. Snapshot everything we will touch BEFORE any write (heavy IO — off the main thread). Abort on failure.
        File backupDir = new File(new File(plugin.getDataFolder(), "backups"),
                "transfer-" + System.currentTimeMillis() + "-" + shortId(from) + "-to-" + shortId(to));
        try {
            Files.createDirectories(backupDir.toPath());
            boolean dbSnap;
            try {
                dbSnap = db.backupTo(new File(backupDir, "tricore.db"));
            } catch (RuntimeException e) {
                return fail(resp, "DB snapshot failed (aborted, nothing changed): " + e.getMessage());
            }
            if (!dbSnap) {
                warnings.add("No database file snapshot (non-SQLite backend) — the SQL move is still atomic, but there is no DB rollback file.");
            }
            backupDataAndWorldFiles(backupDir, worldFolder, from, to);
        } catch (IOException e) {
            return fail(resp, "Could not create a backup before transferring (aborted, nothing changed): " + e.getMessage());
        }

        // 2. SQL move — atomic (thread-safe; off main). On failure nothing is committed; abort before touching files.
        Map<String, Integer> sqlMoved;
        try {
            sqlMoved = db.transferPlayer(from, to, destName);
        } catch (DbAdmin.DbAdminException e) {
            return fail(resp, "SQL transfer failed (rolled back, nothing changed): " + e.getMessage());
        }

        // 3. File-backed stores, through their managers (quick in-memory + small saves) — on the MAIN thread, since
        //    they mutate live plugin state read by gameplay. Each is null-guarded per module + best-effort + reported.
        List<Map<String, Object>> stores = new ArrayList<>();
        try {
            onMain(() -> {
                GraveManager graves = plugin.getGraveManager();
                if (graves != null) {
                    runStore(stores, warnings, "graves", () -> graves.store().reassignPlayer(from, to, destName) + " grave(s)");
                }
                DungeonModule dungeon = plugin.getDungeonModule();
                if (dungeon != null) {
                    if (dungeon.rngMeter() != null) {
                        runStore(stores, warnings, "dungeon RNG meter",
                                () -> dungeon.rngMeter().store().reassign(from, to) ? "moved" : "nothing to move");
                    }
                    if (dungeon.rewardChests() != null) {
                        runStore(stores, warnings, "dungeon rewards",
                                () -> dungeon.rewardChests().reassign(from, to) + " store(s)");
                    }
                }
                MonumentModule monument = plugin.getMonumentModule();
                if (monument != null) {
                    if (monument.dataStore() != null) {
                        runStore(stores, warnings, "monument relics",
                                () -> monument.dataStore().reassignActivatedBy(from, to) + " relic(s)");
                    }
                    if (monument.challengeManager() != null && monument.challengeManager().progress() != null) {
                        runStore(stores, warnings, "monument challenges",
                                () -> monument.challengeManager().progress().reassign(from, to) + " challenge(s)");
                    }
                }
                return null;
            });
        } catch (Exception e) {
            warnings.add("File-backed store transfer error: " + e.getMessage());
        }

        // 4. Vanilla world data / items (heavy IO — off main). Re-check the online guard first (defence-in-depth
        //    against a login between the first guard and now); skip the move if a player came online.
        List<Map<String, Object>> worldMoves = new ArrayList<>();
        boolean onlineNow;
        try {
            onlineNow = Boolean.TRUE.equals(onMain(() -> Bukkit.getPlayer(from) != null || Bukkit.getPlayer(to) != null));
        } catch (Exception e) {
            onlineNow = true; // fail safe: don't move world files if we can't confirm both are offline
        }
        if (onlineNow) {
            warnings.add("A player came online mid-transfer — world data / items were NOT moved. Re-run while both are offline.");
        } else {
            worldMoves = moveWorldFiles(worldFolder, from, to, warnings);
        }

        resp.put("ok", true);
        resp.put("from", identity(fromName == null ? "" : fromName.trim(), from, false));
        resp.put("to", identity(destName, to, false));
        resp.put("sql", sqlMoved);
        resp.put("stores", stores);
        resp.put("world", worldMoves);
        resp.put("backup", backupDir.getName());
        resp.put("warnings", warnings);
        return resp;
    }

    /** Run {@code c} on the main thread and wait for the result (or run inline if already on the main thread). */
    private <T> T onMain(Callable<T> c) throws Exception {
        if (Bukkit.isPrimaryThread()) return c.call();
        return Bukkit.getScheduler().callSyncMethod(plugin, c).get(30, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ backups

    /** Back up all affected data/*.yml and both identities' world files into {@code backupDir}. The database itself is
     *  snapshotted separately via {@link Storage#backupTo} (WAL-safe), so it is not file-copied here. */
    private void backupDataAndWorldFiles(File backupDir, File worldFolder, UUID from, UUID to) throws IOException {
        File data = new File(plugin.getDataFolder(), "data");
        File dataOut = new File(backupDir, "data");
        for (String f : new String[]{"graves.yml", "dungeon-rng.yml", "dungeon-pending-rewards.yml",
                "dungeon-reward-active.yml", "monument.yml", "monument-challenges.yml"}) {
            backupInto(new File(data, f), new File(dataOut, f));
        }
        if (worldFolder != null) {
            File wOut = new File(backupDir, "world");
            for (UUID id : new UUID[]{from, to}) {
                for (WorldFile wf : worldFiles(worldFolder, id, id)) {
                    backupInto(wf.source(), new File(wOut, wf.source().getParentFile().getName() + "-" + wf.source().getName()));
                }
            }
        }
    }

    /** Copy {@code src} → {@code dst} (creating parents) only if {@code src} exists. */
    private static void backupInto(File src, File dst) throws IOException {
        if (src == null || !src.isFile()) return;
        Files.createDirectories(dst.getParentFile().toPath());
        Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    // ------------------------------------------------------------------ world files (vanilla playerdata/items)

    /** Move every existing source world file onto the destination (overwrite = source-wins), atomically where the
     *  platform supports it (source and destination share the playerdata dir, so a rename is atomic). */
    private List<Map<String, Object>> moveWorldFiles(File worldFolder, UUID from, UUID to, List<String> warnings) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (worldFolder == null) {
            warnings.add("No world folder found — skipped world data / items.");
            return out;
        }
        for (WorldFile wf : worldFiles(worldFolder, from, to)) {
            if (!wf.source().isFile()) continue; // only move what the source actually has
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("file", wf.source().getParentFile().getName() + "/" + wf.source().getName());
            try {
                Files.createDirectories(wf.dest().getParentFile().toPath());
                try {
                    Files.move(wf.source().toPath(), wf.dest().toPath(),
                            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException amnse) {
                    Files.copy(wf.source().toPath(), wf.dest().toPath(), StandardCopyOption.REPLACE_EXISTING);
                    Files.deleteIfExists(wf.source().toPath());
                }
                m.put("action", "moved → " + wf.dest().getName());
            } catch (IOException e) {
                m.put("action", "FAILED: " + e.getMessage());
                warnings.add("World file " + wf.source().getName() + " failed to move: " + e.getMessage());
            }
            out.add(m);
        }
        if (out.isEmpty()) warnings.add("Source had no world data / items to move.");
        return out;
    }

    /** The four vanilla per-player files (playerdata .dat + .dat_old, advancements, stats) as source→dest pairs. */
    private static List<WorldFile> worldFiles(File world, UUID from, UUID to) {
        File pd = new File(world, "playerdata");
        File adv = new File(world, "advancements");
        File st = new File(world, "stats");
        List<WorldFile> list = new ArrayList<>();
        list.add(new WorldFile(new File(pd, from + ".dat"), new File(pd, to + ".dat")));
        list.add(new WorldFile(new File(pd, from + ".dat_old"), new File(pd, to + ".dat_old")));
        list.add(new WorldFile(new File(adv, from + ".json"), new File(adv, to + ".json")));
        list.add(new WorldFile(new File(st, from + ".json"), new File(st, to + ".json")));
        return list;
    }

    private Map<String, Object> worldFilesPresent(UUID id) {
        File world = worldFolder();
        Map<String, Object> m = new LinkedHashMap<>();
        if (world == null) {
            m.put("playerdata", false);
            m.put("advancements", false);
            m.put("stats", false);
            return m;
        }
        m.put("playerdata", new File(new File(world, "playerdata"), id + ".dat").isFile());
        m.put("advancements", new File(new File(world, "advancements"), id + ".json").isFile());
        m.put("stats", new File(new File(world, "stats"), id + ".json").isFile());
        return m;
    }

    private boolean anyWorldFile(UUID id) {
        Map<String, Object> m = worldFilesPresent(id);
        return Boolean.TRUE.equals(m.get("playerdata"))
                || Boolean.TRUE.equals(m.get("advancements"))
                || Boolean.TRUE.equals(m.get("stats"));
    }

    /** The primary (overworld) world folder, which holds all players' playerdata/advancements/stats, or null. */
    private File worldFolder() {
        List<World> worlds = Bukkit.getWorlds();
        return worlds.isEmpty() ? null : worlds.get(0).getWorldFolder();
    }

    private record WorldFile(File source, File dest) {}

    // ------------------------------------------------------------------ helpers

    private interface StoreOp {
        String run() throws Exception;
    }

    /** Run one file-backed store's reassign, recording its outcome (or the failure) without aborting the transfer. */
    private static void runStore(List<Map<String, Object>> out, List<String> warnings, String name, StoreOp op) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("store", name);
        try {
            m.put("result", op.run());
        } catch (Throwable t) {
            m.put("result", "FAILED: " + t.getMessage());
            warnings.add(name + " transfer failed: " + t.getMessage());
        }
        out.add(m);
    }

    private long countRows(String table, String column, UUID id) {
        try {
            return db.adminSelect(table, null, Map.of(column, id.toString()), 1, 0).total();
        } catch (RuntimeException e) {
            return 0L;
        }
    }

    private static Map<String, Object> identity(String name, UUID uuid, boolean online) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("uuid", uuid.toString());
        m.put("online", online);
        return m;
    }

    private static Map<String, Object> row(String table, long src, long dst) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("table", table);
        m.put("sourceRows", src);
        m.put("destRows", dst);
        return m;
    }

    private static Map<String, Object> fail(Map<String, Object> resp, String error) {
        resp.put("ok", false);
        resp.put("error", error);
        return resp;
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }
}
