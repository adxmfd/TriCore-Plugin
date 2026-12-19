package com.civworld;

import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * The custom overworld generator. It <b>replaces only the noise step</b>: {@link #generateNoise} lays down
 * stone/deepslate/water shaped by the island mask + coastline falloff, then vanilla is left to build the
 * surface, carve caves, decorate, place structures and spawn mobs (via the {@code shouldGenerate*} toggles),
 * keyed off the biomes from {@link CivilizationBiomeProvider}.
 *
 * <p>One generator instance serves the world; per-seed {@link TerrainSampler}s are cached so config reloads
 * pick up new noise/scale values for newly generated chunks without disturbing existing ones.
 */
public final class CivilizationChunkGenerator extends ChunkGenerator {

    private static final Logger LOG = Logger.getLogger("CivilizationWorldGen");

    private volatile CivWorldConfig config;
    private final ConcurrentHashMap<Long, TerrainSampler> samplers = new ConcurrentHashMap<>();
    private final AtomicInteger invalidHeightWarnings = new AtomicInteger(); // throttle bad-height logging
    private final AtomicInteger debugChunksLogged = new AtomicInteger();     // throttle debug-range logging

    public CivilizationChunkGenerator(CivWorldConfig config) {
        this.config = config;
    }

    /** Swap in a fresh config (on /civworld reload) and drop cached samplers so new chunks use it. */
    public void applyConfig(CivWorldConfig config) {
        this.config = config;
        samplers.clear();
    }

    public CivWorldConfig config() {
        return config;
    }

    long resolvedSeed(WorldInfo world) {
        CivWorldConfig c = config;
        return c.seedOverride != 0 ? c.seedOverride : world.getSeed();
    }

    /** The terrain sampler for this world's resolved seed (built once, then cached). */
    public TerrainSampler sampler(WorldInfo world) {
        long seed = resolvedSeed(world);
        return samplers.computeIfAbsent(seed, s -> new TerrainSampler(config, new NoiseBank(s)));
    }

    // ------------------------------------------------------------------ terrain (noise step only)

    @Override
    public void generateNoise(WorldInfo world, Random random, int chunkX, int chunkZ, ChunkData chunk) {
        CivWorldConfig c = config;
        TerrainSampler s = sampler(world);
        int minY = chunk.getMinHeight();
        int maxY = chunk.getMaxHeight();
        int sea = c.waterLevel;
        int chunkMinTop = Integer.MAX_VALUE;
        int chunkMaxTop = Integer.MIN_VALUE;

        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int worldX = (chunkX << 4) + lx;
                int worldZ = (chunkZ << 4) + lz;

                double rawTop = s.surfaceHeight(worldX, worldZ);
                if (Double.isNaN(rawTop) || Double.isInfinite(rawTop) || rawTop < minY || rawTop > maxY) {
                    warnInvalidHeight(worldX, worldZ, rawTop);
                }
                int top = (int) Math.round(rawTop);
                if (top < minY + 1) top = minY + 1;
                if (top > maxY - 1) top = maxY - 1;
                if (top < chunkMinTop) chunkMinTop = top;
                if (top > chunkMaxTop) chunkMaxTop = top;

                int solidStart = minY + 1; // bedrock occupies the very bottom

                // Deepslate below Y=0, stone from Y=0 up to the surface. setRegion max is EXCLUSIVE.
                if (top >= 0) {
                    if (solidStart <= -1) {
                        chunk.setRegion(lx, solidStart, lz, lx + 1, 0, lz + 1, Material.DEEPSLATE);
                    }
                    int stoneBottom = Math.max(0, solidStart);
                    chunk.setRegion(lx, stoneBottom, lz, lx + 1, top + 1, lz + 1, Material.STONE);
                } else {
                    chunk.setRegion(lx, solidStart, lz, lx + 1, top + 1, lz + 1, Material.DEEPSLATE);
                }

                // Fill ocean water up to sea level over submerged columns.
                if (top < sea) {
                    chunk.setRegion(lx, top + 1, lz, lx + 1, sea + 1, lz + 1, Material.WATER);
                }

                // Rough bedrock floor (deterministic per-chunk random).
                chunk.setBlock(lx, minY, lz, Material.BEDROCK);
                for (int by = 1; by <= 4; by++) {
                    if (random.nextInt(5) >= by) {
                        chunk.setBlock(lx, minY + by, lz, Material.BEDROCK);
                    }
                }
            }
        }

        if (c.debug && debugChunksLogged.get() < 64) {
            debugChunksLogged.incrementAndGet();
            LOG.info(String.format("[debug] chunk (%d,%d) surface Y range %d..%d (sea=%d)",
                    chunkX, chunkZ, chunkMinTop, chunkMaxTop, sea));
        }
    }

    /** Logs the first handful of out-of-range/NaN surface heights so a generation bug is visible, not silent. */
    private void warnInvalidHeight(int x, int z, double raw) {
        if (invalidHeightWarnings.getAndIncrement() < 20) {
            LOG.warning("Invalid surface height " + raw + " at x=" + x + ", z=" + z
                    + " — clamped. (This indicates a terrain-generation bug.)");
        }
    }

    // ------------------------------------------------------------------ hand the rest to vanilla

    // Modern WorldInfo-variant toggles (Paper calls these). We generate the noise; vanilla does the rest.
    @Override public boolean shouldGenerateNoise(WorldInfo w, Random r, int cx, int cz) { return false; }
    @Override public boolean shouldGenerateSurface(WorldInfo w, Random r, int cx, int cz) { return true; }
    @Override public boolean shouldGenerateCaves(WorldInfo w, Random r, int cx, int cz) { return true; }
    @Override public boolean shouldGenerateDecorations(WorldInfo w, Random r, int cx, int cz) { return true; }
    @Override public boolean shouldGenerateMobs(WorldInfo w, Random r, int cx, int cz) { return true; }
    @Override public boolean shouldGenerateStructures(WorldInfo w, Random r, int cx, int cz) { return true; }
    @Override public boolean shouldGenerateBedrock() { return false; }     // we place bedrock ourselves

    @Override
    public BiomeProvider getDefaultBiomeProvider(WorldInfo world) {
        return new CivilizationBiomeProvider(this);
    }

    @Override
    public int getBaseHeight(WorldInfo world, Random random, int x, int z, HeightMap heightMap) {
        double h = sampler(world).surfaceHeight(x, z);
        int surface = (int) Math.round(Math.max(h, config.waterLevel));
        return Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, surface));
    }

    @Override
    public Location getFixedSpawnLocation(World world, Random random) {
        // Spawn on the central neutral island.
        double h = sampler(world).surfaceHeight(0, 0);
        int y = (int) Math.round(Math.max(h, config.waterLevel)) + 1;
        return new Location(world, 0.5, y, 0.5);
    }

    @Override
    public boolean isParallelCapable() {
        return true; // stateless per-query; safe for Paper's parallel chunk workers
    }
}
