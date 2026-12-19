package com.tricore.monument.storage;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Persistent Monument state, stored in {@code plugins/TriCore/data/monument.yml} (kept separate from the
 * editable {@code monument.yml} config, matching TriCore's spawn.yml pattern). Only activation facts live
 * here — everything visual is reconstructed from config on load.
 *
 * <p>Progression writes are flushed to disk immediately: losing "a relic was placed" to a crash would be a
 * serious regression, and the file is tiny (12 relics).
 */
public final class MonumentDataStore {

    private final Plugin plugin;
    private final File file;
    private FileConfiguration data;

    public MonumentDataStore(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(new File(plugin.getDataFolder(), "data"), "monument.yml");
        load();
    }

    public void load() {
        if (!file.exists()) {
            data = new YamlConfiguration();
            return;
        }
        data = YamlConfiguration.loadConfiguration(file);
    }

    /** Flushes state to disk. Called after every progression change. */
    public synchronized void save() {
        try {
            File parent = file.getParentFile();
            if (parent != null) parent.mkdirs();
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save monument data: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ relic state

    public boolean isActivated(String relicId) {
        return data.getBoolean("relics." + relicId + ".activated", false);
    }

    public Set<String> activatedRelics() {
        Set<String> out = new LinkedHashSet<>();
        if (data.getConfigurationSection("relics") == null) return out;
        for (String id : data.getConfigurationSection("relics").getKeys(false)) {
            if (data.getBoolean("relics." + id + ".activated", false)) out.add(id);
        }
        return out;
    }

    public UUID activatedBy(String relicId) {
        String raw = data.getString("relics." + relicId + ".activatedBy");
        if (raw == null) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public long activatedAt(String relicId) {
        return data.getLong("relics." + relicId + ".activatedAt", 0L);
    }

    /** Marks a relic activated and immediately persists. */
    public void setActivated(String relicId, UUID by, long atEpochMillis) {
        data.set("relics." + relicId + ".activated", true);
        data.set("relics." + relicId + ".activatedBy", by == null ? null : by.toString());
        data.set("relics." + relicId + ".activatedAt", atEpochMillis);
        save();
    }

    /**
     * Repoint any relic whose {@code activatedBy} is {@code from} to {@code to}, preserving the activation flag and
     * the original {@code activatedAt}. Single-owner per relic, so source-wins is inherent. Saves once.
     *
     * @return the number of relics changed
     */
    public synchronized int reassignActivatedBy(UUID from, UUID to) {
        if (data.getConfigurationSection("relics") == null) return 0;
        int changed = 0;
        for (String id : data.getConfigurationSection("relics").getKeys(false)) {
            if (from.equals(activatedBy(id))) {
                data.set("relics." + id + ".activatedBy", to.toString());
                changed++;
            }
        }
        if (changed > 0) save();
        return changed;
    }

    /** Clears a relic's activation (admin reset) and immediately persists. */
    public void clear(String relicId) {
        data.set("relics." + relicId, null);
        save();
    }

    public void clearAll() {
        data.set("relics", null);
        data.set("currentStage", 0);
        data.set("completed", false);
        save();
    }

    // ------------------------------------------------------------------ core progression

    public int currentStage() {
        return data.getInt("currentStage", 0);
    }

    public void setCurrentStage(int stage) {
        data.set("currentStage", stage);
        save();
    }

    public boolean completed() {
        return data.getBoolean("completed", false);
    }

    public void setCompleted(boolean completed) {
        data.set("completed", completed);
        save();
    }
}
