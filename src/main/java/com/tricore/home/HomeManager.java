package com.tricore.home;

import com.tricore.storage.Home;
import com.tricore.storage.Storage;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Owns the in-memory home cache and mediates every read/write against the {@link Database}.
 *
 * <p>Online players are cached on join ({@link #loadPlayer(UUID)}) and evicted on quit
 * ({@link #unloadPlayer(UUID)}). All player-facing lookups therefore hit RAM. Writes update the
 * cache synchronously (on the main thread) and persist on an async task, because every
 * {@code Database} method is {@code synchronized} and safe to call off-thread.
 *
 * <p>Offline/admin lookups fall through to the database directly and are deliberately never cached.
 */
public final class HomeManager {

    /** Permission stem whose numeric suffix caps a player's home count (highest wins). */
    private static final String LIMIT_PREFIX = "tricore.home.limit.";
    /** Home names are restricted so they map cleanly to table keys and command arguments. */
    private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    private final JavaPlugin plugin;
    private final Storage db;
    private volatile com.tricore.sync.SyncManager sync; // optional cross-server cache invalidation

    /** uuid -> (lowercased home name -> home). Outer map is concurrent so async loads publish safely. */
    private final Map<UUID, Map<String, Home>> cache = new ConcurrentHashMap<>();

    private int defaultMaxHomes;

    public HomeManager(JavaPlugin plugin, Storage db) {
        this.plugin = plugin;
        this.db = db;
        reload();
    }

    /** Re-reads configuration values that may have changed on a {@code /tricore reload}. */
    public void reload() {
        this.defaultMaxHomes = plugin.getConfig().getInt("homes.default-max-homes", 3);
    }

    /** Injects the cross-server sync manager so home edits invalidate other backends' caches. */
    public void setSyncManager(com.tricore.sync.SyncManager sync) {
        this.sync = sync;
    }

    /** Loads a player's homes into the cache off the main thread. Call this on join. */
    public void loadPlayer(UUID uuid) {
        db.execute(() -> {
            // loadHomes already returns a fresh, insertion-ordered map keyed by lowercased name.
            Map<String, Home> loaded = db.loadHomes(uuid);
            cache.put(uuid, loaded);
        });
    }

    /** Drops a player's cache entry. Call this on quit. */
    public void unloadPlayer(UUID uuid) {
        cache.remove(uuid);
    }

    /**
     * @return an unmodifiable, insertion-ordered snapshot of the player's homes (lowercased keys).
     *         Cached players are served from RAM; anyone else is read straight from the DB and is
     *         <em>not</em> cached (supports offline admin lookups).
     */
    public Map<String, Home> getHomes(UUID uuid) {
        Map<String, Home> cached = cache.get(uuid);
        if (cached != null) {
            // Copy so callers can iterate freely while the main thread mutates the live map.
            return Collections.unmodifiableMap(new LinkedHashMap<>(cached));
        }
        return Collections.unmodifiableMap(db.loadHomes(uuid));
    }

    /** Case-insensitive single-home lookup. */
    public Home getHome(UUID uuid, String name) {
        if (name == null) return null;
        return getHomes(uuid).get(name.toLowerCase(Locale.ROOT));
    }

    /** Creates or overwrites a home: updates the cache (if present) and persists asynchronously. */
    public void setHome(UUID uuid, Home home) {
        Map<String, Home> cached = cache.get(uuid);
        if (cached != null) {
            cached.put(home.name().toLowerCase(Locale.ROOT), home);
        }
        db.execute(() -> db.saveHome(uuid, home));
        if (sync != null) sync.publishInvalidate(uuid);
    }

    /**
     * Deletes a home, updating the cache when present and persisting asynchronously.
     *
     * @return {@code true} if a home by that name existed prior to deletion.
     */
    public boolean deleteHome(UUID uuid, String name) {
        String key = name.toLowerCase(Locale.ROOT);
        boolean existed;
        Map<String, Home> cached = cache.get(uuid);
        if (cached != null) {
            existed = cached.remove(key) != null;
        } else {
            // Offline target: we still need an accurate "did it exist" answer for the command layer.
            existed = db.loadHomes(uuid).containsKey(key);
        }
        db.execute(() -> db.deleteHome(uuid, name));
        if (sync != null) sync.publishInvalidate(uuid);
        return existed;
    }

    /**
     * Resolves a player's maximum home count:
     * <ol>
     *     <li>{@code tricore.home.unlimited} -> {@link Integer#MAX_VALUE};</li>
     *     <li>otherwise the highest {@code tricore.home.limit.<n>} they hold;</li>
     *     <li>otherwise {@code homes.default-max-homes};</li>
     *     <li>plus the Monument's Unity Blessing (Homeward Bond): +1 while the Unity relic is inserted.</li>
     * </ol>
     * The Unity bonus is computed dynamically (never written to anyone's data), so it applies to every player
     * automatically and vanishes the moment the Unity relic is reset.
     */
    public int getMaxHomes(Player player) {
        if (player.hasPermission("tricore.home.unlimited")) {
            return Integer.MAX_VALUE;
        }
        int max = -1;
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue()) continue; // only positively-granted nodes count
            String perm = info.getPermission();
            if (perm == null) continue;
            String lower = perm.toLowerCase(Locale.ROOT);
            if (!lower.startsWith(LIMIT_PREFIX)) continue;
            try {
                int n = Integer.parseInt(lower.substring(LIMIT_PREFIX.length()));
                if (n > max) max = n;
            } catch (NumberFormatException ignored) {
                // e.g. a "tricore.home.limit.*" wildcard - not a concrete cap, so skip it.
            }
        }
        // Monument's Unity Blessing no longer grants extra homes — it's a survival buff now (Strength in Numbers).
        return max >= 0 ? max : defaultMaxHomes;
    }

    /** @return whether {@code name} is a legal home name (non-empty, {@code [A-Za-z0-9_-]}, <= 32). */
    public boolean isValidHomeName(String name) {
        return name != null && !name.isEmpty() && VALID_NAME.matcher(name).matches();
    }
}
