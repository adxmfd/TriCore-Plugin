package com.tricore.warp;

import com.tricore.storage.Storage;
import com.tricore.storage.Warp;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Owns the single, server-wide warp cache and mediates every read/write against the {@link Database}.
 *
 * <p>Unlike {@link com.tricore.home.HomeManager} there is <em>one</em> global cache (warps aren't
 * per-player): it is (re)loaded off the main thread in {@link #loadAll()} and the swap into the live
 * cache happens back on the main thread, so command handlers (also main-thread) never observe a
 * partially-loaded set. Writes update the cache on the main thread and persist asynchronously —
 * every {@link Database} method is {@code synchronized} and safe to call off-thread.
 */
public final class WarpManager {

    /** Per-warp access node for warps flagged {@code restricted}. */
    public static final String ACCESS_PREFIX = "tricore.warp.access.";
    /** Warp names are restricted so they map cleanly to table keys and command arguments. */
    private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    private final JavaPlugin plugin;
    private final Storage db;

    /** lowercased warp name -> warp. Concurrent so the async (re)load can publish safely. */
    private final Map<String, Warp> cache = new ConcurrentHashMap<>();

    public WarpManager(JavaPlugin plugin, Storage db) {
        this.plugin = plugin;
        this.db = db;
        loadAll();
    }

    /**
     * No-op: warps have no config, and the in-memory cache is authoritative (kept in sync by
     * {@link #setWarp}/{@link #deleteWarp}). We deliberately do <em>not</em> re-read the DB here — that
     * would race pending fire-and-forget writes on a {@code /tricore reload} (a just-created warp could
     * be dropped, or a just-deleted one reappear). Mirrors {@link com.tricore.home.HomeManager}, which
     * likewise does not reload its cache on reload. The cache is built once in the constructor.
     */
    public void reload() {
        // intentionally empty
    }

    /** Loads every warp off the main thread, then swaps them into the cache on the main thread. */
    public void loadAll() {
        db.execute(() -> {
            Map<String, Warp> loaded = db.loadWarps();
            Bukkit.getScheduler().runTask(plugin, () -> {
                cache.clear();
                cache.putAll(loaded);
            });
        });
    }

    /**
     * @return an unmodifiable snapshot of every warp, ordered alphabetically by (lowercased) name so
     *         listings and menus are always stable regardless of the cache's internal iteration order.
     */
    public Map<String, Warp> getWarps() {
        return Collections.unmodifiableMap(new java.util.TreeMap<>(cache));
    }

    /** Case-insensitive single-warp lookup. */
    public Warp getWarp(String name) {
        if (name == null) return null;
        return cache.get(name.toLowerCase(Locale.ROOT));
    }

    /** Creates or overwrites a warp: updates the cache and persists asynchronously. */
    public void setWarp(Warp warp) {
        cache.put(warp.name().toLowerCase(Locale.ROOT), warp);
        db.execute(() -> db.saveWarp(warp));
    }

    /**
     * Deletes a warp, updating the cache and persisting asynchronously.
     *
     * @return {@code true} if a warp by that name existed prior to deletion.
     */
    public boolean deleteWarp(String name) {
        boolean existed = cache.remove(name.toLowerCase(Locale.ROOT)) != null;
        db.execute(() -> db.deleteWarp(name));
        return existed;
    }

    /**
     * @return whether {@code player} may use {@code warp}: always true for an unrestricted warp,
     *         otherwise they must hold {@code tricore.warp.access.<name>}.
     */
    public boolean canAccess(Player player, Warp warp) {
        return !warp.restricted() || player.hasPermission(ACCESS_PREFIX + warp.name().toLowerCase(Locale.ROOT));
    }

    /** @return whether {@code name} is a legal warp name (non-empty, {@code [A-Za-z0-9_-]}, <= 32). */
    public boolean isValidWarpName(String name) {
        return name != null && !name.isEmpty() && VALID_NAME.matcher(name).matches();
    }

    /**
     * One-time importer for EssentialsX warps ({@code plugins/Essentials/warps/*.yml}). Runs off the
     * main thread; existing TriCore warps are never overwritten. Reports the outcome to {@code sender}
     * on the main thread.
     */
    public void importEssentials(CommandSender sender, java.util.function.BiConsumer<CommandSender, Integer> onDone) {
        File dir = new File(plugin.getDataFolder().getParentFile(), "Essentials/warps");
        db.execute(() -> {
            int imported = 0;
            File[] files = dir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".yml"));
            if (files != null) {
                for (File file : files) {
                    Warp warp = parseEssentialsWarp(file);
                    if (warp == null) continue;
                    // Don't clobber a warp an admin already created in TriCore.
                    if (db.loadWarps().containsKey(warp.name().toLowerCase(Locale.ROOT))) continue;
                    db.saveWarp(warp);
                    imported++;
                }
            }
            int total = imported;
            Bukkit.getScheduler().runTask(plugin, () -> {
                loadAll();
                onDone.accept(sender, total);
            });
        });
    }

    /** Parses one Essentials warp YAML into a {@link Warp}, or null if it is unreadable/invalid. */
    private Warp parseEssentialsWarp(File file) {
        try {
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
            String name = yml.getString("name");
            if (name == null || name.isBlank()) {
                // Essentials names the warp after the file (minus .yml) when the key is absent.
                String fn = file.getName();
                name = fn.substring(0, fn.length() - 4);
            }
            if (!isValidWarpName(name)) return null;
            String worldRef = yml.getString("world");
            if (worldRef == null || worldRef.isBlank()) return null;
            // Essentials stores either a world name or a world UUID.
            World world = Bukkit.getWorld(worldRef);
            if (world == null) {
                try {
                    world = Bukkit.getWorld(UUID.fromString(worldRef));
                } catch (IllegalArgumentException ignored) {
                    // not a UUID; fall through
                }
            }
            if (world == null) return null;
            double x = yml.getDouble("x");
            double y = yml.getDouble("y");
            double z = yml.getDouble("z");
            float yaw = (float) yml.getDouble("yaw");
            float pitch = (float) yml.getDouble("pitch");
            return new Warp(name, world.getName(), x, y, z, yaw, pitch, "essentials-import", false);
        } catch (Throwable t) {
            plugin.getLogger().warning("Could not import Essentials warp " + file.getName() + ": " + t.getMessage());
            return null;
        }
    }
}
