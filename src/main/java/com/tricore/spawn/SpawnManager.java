package com.tricore.spawn;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;

/**
 * Stores the single server spawn location that {@code /spawn} teleports to. Persisted to its own
 * {@code spawn.yml} in the data folder (rather than config.yml, so admins editing config never touch
 * it and its comments are never clobbered by a programmatic save).
 */
public final class SpawnManager {

    private final JavaPlugin plugin;
    private final File file;
    private volatile Location spawn; // resolved location, or null if unset / its world isn't loaded

    public SpawnManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "spawn.yml");
        load();
    }

    public void reload() {
        load();
    }

    private void load() {
        spawn = null;
        if (!file.exists()) return;
        FileConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        String worldName = cfg.getString("spawn.world");
        if (worldName == null) return;
        World world = Bukkit.getWorld(worldName);
        if (world == null) return; // world not loaded (yet) — retried lazily by getSpawn()
        spawn = new Location(world, cfg.getDouble("spawn.x"), cfg.getDouble("spawn.y"), cfg.getDouble("spawn.z"),
                (float) cfg.getDouble("spawn.yaw"), (float) cfg.getDouble("spawn.pitch"));
    }

    /** @return a copy of the spawn location, or null if it hasn't been set (or its world is missing). */
    public Location getSpawn() {
        if (spawn == null && file.exists()) load(); // world may have become available after enable
        return spawn == null ? null : spawn.clone();
    }

    public void setSpawn(Location location) {
        spawn = location.clone();
        FileConfiguration cfg = new YamlConfiguration();
        cfg.set("spawn.world", location.getWorld().getName());
        cfg.set("spawn.x", location.getX());
        cfg.set("spawn.y", location.getY());
        cfg.set("spawn.z", location.getZ());
        cfg.set("spawn.yaw", (double) location.getYaw());
        cfg.set("spawn.pitch", (double) location.getPitch());
        try {
            cfg.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save spawn.yml: " + e.getMessage());
        }
    }
}
