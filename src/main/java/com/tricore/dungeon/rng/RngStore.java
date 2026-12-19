package com.tricore.dungeon.rng;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

/**
 * Persistence for RNG-meter progress + selected targets ({@code canon/rng-meter.md} §8). Account progression —
 * per player, per dungeon, per item — that survives restarts and is <b>never</b> an item/tradeable. Backed by
 * {@code data/dungeon-rng.yml} with a debounced save (writes are rare: run completion + selection changes).
 *
 * <p>(Canon specifies SQLite/MySQL tables; R6 ships this equivalent file store to keep the acquisition loop stable
 * without surgery on the shared {@code Storage} interface — a straight DB migration is a documented follow-up.)
 */
public final class RngStore {

    private final JavaPlugin plugin;
    private final File file;
    private final YamlConfiguration yml;
    private boolean saveQueued;

    public RngStore(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "data/dungeon-rng.yml");
        this.yml = file.exists() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
    }

    private static String progressPath(UUID uuid, String dungeon, String item) {
        return "progress." + uuid + "." + dungeon + "." + item;
    }

    private static String selectedPath(UUID uuid, String dungeon) {
        return "selected." + uuid + "." + dungeon;
    }

    /** Meter progress 0..1 for a player's item in a dungeon (0 if never touched). */
    public double getProgress(UUID uuid, String dungeon, String item) {
        return Math.max(0.0, Math.min(1.0, yml.getDouble(progressPath(uuid, dungeon, item), 0.0)));
    }

    public void setProgress(UUID uuid, String dungeon, String item, double x) {
        yml.set(progressPath(uuid, dungeon, item), Math.max(0.0, Math.min(1.0, x)));
        queueSave();
    }

    /** The selected active target for this player+dungeon, or null. */
    public String getSelected(UUID uuid, String dungeon) {
        return yml.getString(selectedPath(uuid, dungeon));
    }

    public void setSelected(UUID uuid, String dungeon, String item) {
        yml.set(selectedPath(uuid, dungeon), item);
        queueSave();
    }

    /** Clear all meters for a dungeon (admin), or every dungeon when {@code dungeon} is null. */
    public void clear(UUID uuid, String dungeon) {
        if (dungeon == null) {
            yml.set("progress." + uuid, null);
            yml.set("selected." + uuid, null);
        } else {
            yml.set("progress." + uuid + "." + dungeon, null);
            yml.set(selectedPath(uuid, dungeon), null);
        }
        queueSave();
    }

    /**
     * Move all RNG-meter progress + target selections from {@code from} to {@code to} (source-wins: the source's
     * value overwrites the destination's on any per-dungeon/per-item clash), then clear {@code from}. Saves now.
     *
     * @return true if anything was moved
     */
    public boolean reassign(UUID from, UUID to) {
        if (from.equals(to)) return false; // self-transfer would null out the subtree it just copied
        boolean any = false;
        var progFrom = yml.getConfigurationSection("progress." + from);
        if (progFrom != null) {
            for (String dungeon : progFrom.getKeys(false)) {
                var d = progFrom.getConfigurationSection(dungeon);
                if (d == null) continue;
                for (String item : d.getKeys(false)) {
                    yml.set("progress." + to + "." + dungeon + "." + item, d.getDouble(item));
                    any = true;
                }
            }
        }
        var selFrom = yml.getConfigurationSection("selected." + from);
        if (selFrom != null) {
            for (String dungeon : selFrom.getKeys(false)) {
                yml.set("selected." + to + "." + dungeon, selFrom.getString(dungeon));
                any = true;
            }
        }
        if (yml.contains("progress." + from) || yml.contains("selected." + from)) {
            yml.set("progress." + from, null);
            yml.set("selected." + from, null);
            saveNow();
        }
        return any;
    }

    // ------------------------------------------------------------------ persistence

    private void queueSave() {
        if (saveQueued) return;
        saveQueued = true;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            saveNow();
            saveQueued = false;
        }, 100L); // coalesce bursts (~5s)
    }

    public void saveNow() {
        try {
            File dir = file.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            yml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("[Dungeon] could not save dungeon-rng.yml: " + e.getMessage());
        }
    }
}
