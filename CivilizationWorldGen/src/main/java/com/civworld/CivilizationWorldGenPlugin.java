package com.civworld;

import com.civworld.command.CivWorldCommand;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * CivilizationWorldGen entry point. Owns the (single, shared) {@link CivilizationChunkGenerator}, exposes it
 * to Bukkit via {@link #getDefaultWorldGenerator} (for bukkit.yml / Multiverse), and can auto-create the
 * configured world on enable. Standalone — no dependency on any other plugin.
 */
public final class CivilizationWorldGenPlugin extends JavaPlugin {

    private volatile CivWorldConfig config;
    private volatile CivilizationChunkGenerator generator;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadConfiguration();

        var command = getCommand("civworld");
        if (command != null) command.setExecutor(new CivWorldCommand(this));

        getLogger().info("CivilizationWorldGen enabled — custom generator ready for world '"
                + config.worldName + "'.");
        if (config.outwardWasClamped()) {
            getLogger().warning("Coastline outward push was auto-reduced to keep islands from merging "
                    + "(islands sit close together relative to their radii). Widen the gaps, lower "
                    + "coast.max-outward, or reduce island radii to silence this.");
        }

        if (config.autoCreate) {
            ensureWorld();
        } else {
            getLogger().info("world.auto-create is false — create world '" + config.worldName
                    + "' yourself (bukkit.yml or Multiverse) using generator 'CivilizationWorldGen'.");
        }
    }

    /** (Re)reads config.yml and builds/updates the generator. Affects only chunks generated afterwards. */
    public void loadConfiguration() {
        reloadConfig();
        config = CivWorldConfig.load(getConfig());
        if (generator == null) {
            generator = new CivilizationChunkGenerator(config);
        } else {
            generator.applyConfig(config);
        }
    }

    public CivWorldConfig config() {
        return config;
    }

    /** Called by Bukkit when a world declares this plugin as its generator (bukkit.yml / Multiverse). */
    @Override
    public ChunkGenerator getDefaultWorldGenerator(String worldName, String id) {
        if (generator == null) loadConfiguration();
        getLogger().info("Providing CivilizationWorldGen generator for world '" + worldName + "'.");
        return generator;
    }

    /** Creates + loads the configured world if it is not already present, then applies the world border. */
    public void ensureWorld() {
        World existing = Bukkit.getWorld(config.worldName);
        if (existing != null) {
            getLogger().info("World '" + config.worldName + "' is already loaded — leaving it untouched.");
            applyBorder(existing);
            return;
        }
        try {
            WorldCreator wc = new WorldCreator(config.worldName)
                    .environment(config.environment)
                    .generator(generator);
            if (config.seedOverride != 0) wc.seed(config.seedOverride);
            World world = wc.createWorld();
            if (world == null) {
                getLogger().severe("Failed to create world '" + config.worldName + "'.");
                return;
            }
            getLogger().info("Created world '" + world.getName() + "' (seed " + world.getSeed()
                    + ") with the CivilizationWorldGen generator.");
            applyBorder(world);
        } catch (Throwable t) {
            getLogger().severe("Error creating world '" + config.worldName + "': " + t.getMessage());
        }
    }

    public void applyBorder(World world) {
        if (config.borderSize > 0) {
            world.getWorldBorder().setCenter(0.0, 0.0);
            world.getWorldBorder().setSize(config.borderSize);
        }
    }
}
