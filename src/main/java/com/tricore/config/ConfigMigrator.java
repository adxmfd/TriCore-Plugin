package com.tricore.config;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * Keeps {@code config.yml} and {@code messages.yml} usable across upgrades.
 *
 * <p>Bukkit only writes the bundled resource on first run ({@code saveDefaultConfig}/
 * {@code saveResource(..., false)}), so keys added by a later TriCore version never reach an existing
 * install — players would see raw message paths like {@code auth.locked-out}. {@link #mergeMissingKeys}
 * deep-merges any leaf key that exists in the bundled resource but not on disk, writing the file back
 * only when something was actually added (so up-to-date installs keep their comments untouched).
 *
 * <p>User-managed collections (e.g. {@code chat.tags}, {@code xray.blocks}) are protected: if the
 * section still exists on disk we never re-add default children the admin deleted, but if the whole
 * section was removed we restore the defaults wholesale.
 */
public final class ConfigMigrator {

    /** Current config format. Bump when a rename/move migration is added to {@link #migrateConfig}. */
    public static final int CONFIG_VERSION = 3;

    private ConfigMigrator() {}

    /**
     * Fills in keys present in the bundled {@code resource} but missing from the on-disk copy.
     *
     * @return the number of keys added (0 if the file is absent, up to date, or unreadable).
     */
    public static int mergeMissingKeys(JavaPlugin plugin, String resource, Set<String> protectedSections) {
        File file = new File(plugin.getDataFolder(), resource);
        if (!file.exists()) return 0; // fresh install: saveDefaultConfig/saveResource already wrote everything

        YamlConfiguration defaults = loadBundled(plugin, resource);
        if (defaults == null) return 0;

        FileConfiguration onDisk = YamlConfiguration.loadConfiguration(file);

        // Snapshot which protected sections exist BEFORE merging. We must not consult the live config
        // here: adding a section's first leaf recreates the section, which would otherwise flip the
        // guard mid-loop and cause a wholly-deleted section to be only partially restored.
        Set<String> presentProtected = new HashSet<>();
        for (String section : protectedSections) {
            if (onDisk.contains(section)) presentProtected.add(section);
        }

        int added = 0;
        for (String key : defaults.getKeys(true)) {
            if (defaults.isConfigurationSection(key)) continue;   // copy leaf values only
            if (key.equals("config-version")) continue;           // owned by migrateConfig, never merged
            if (onDisk.contains(key)) continue;
            if (underProtectedCollection(key, presentProtected)) continue;
            onDisk.set(key, defaults.get(key));
            added++;
        }

        if (added > 0) {
            try {
                onDisk.save(file);
                plugin.getLogger().info("Upgraded " + resource + ": added " + added + " new key(s) with defaults.");
            } catch (IOException e) {
                plugin.getLogger().warning("Could not merge new keys into " + resource + ": " + e.getMessage());
                return 0;
            }
        }
        return added;
    }

    /**
     * True when {@code key} lives under one of the {@code presentProtected} sections — a snapshot of the
     * protected sections that existed on disk before the merge began (so a section deleted entirely is
     * absent from the snapshot and gets restored wholesale, while a section still present keeps the
     * admin's deletions of individual children).
     */
    private static boolean underProtectedCollection(String key, Set<String> presentProtected) {
        for (String section : presentProtected) {
            if (key.equals(section) || key.startsWith(section + ".")) return true;
        }
        return false;
    }

    private static YamlConfiguration loadBundled(JavaPlugin plugin, String resource) {
        try (InputStream in = plugin.getResource(resource)) {
            if (in == null) return null;
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            plugin.getLogger().warning("Could not read bundled " + resource + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * Applies any versioned key renames/moves and stamps {@code config-version}. A fresh install ships
     * with the current version (no-op); older installs run through each migration once. Must be called
     * after {@link #mergeMissingKeys} and {@code reloadConfig()} so it sees the merged config.
     */
    public static void migrateConfig(JavaPlugin plugin) {
        FileConfiguration c = plugin.getConfig();
        int version = c.getInt("config-version", 0);
        if (version >= CONFIG_VERSION) return;

        // v2: /forgotpassword must be runnable while unauthenticated, so ensure it's allow-listed
        // (list contents aren't reached by the key-level merge, hence this explicit migration).
        if (version < 2) {
            java.util.List<String> allowed = c.getStringList("auth.allowed-commands");
            if (!allowed.contains("forgotpassword")) {
                allowed.add("forgotpassword");
                c.set("auth.allowed-commands", allowed);
            }
        }

        // v3: the dungeon room mode default changed 'auto' -> 'authored' — PRODUCTION must never silently substitute
        // greybox placeholder rooms. Upgrade the OLD default in place so existing installs adopt the policy on this
        // upgrade; a server that deliberately set 'greybox' or 'authored' is left untouched, and any operator can
        // re-select 'auto' afterwards to re-enable the DEV greybox fallback (this migration runs exactly once).
        if (version < 3) {
            if ("auto".equalsIgnoreCase(c.getString("dungeon.rooms.mode", "authored"))) {
                c.set("dungeon.rooms.mode", "authored");
            }
        }

        c.set("config-version", CONFIG_VERSION);
        plugin.saveConfig();
        if (version > 0) {
            plugin.getLogger().info("Migrated config.yml from version " + version + " to " + CONFIG_VERSION + ".");
        }
    }
}
