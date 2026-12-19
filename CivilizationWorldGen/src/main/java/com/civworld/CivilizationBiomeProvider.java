package com.civworld;

import org.bukkit.block.Biome;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.WorldInfo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chooses biomes that match the plugin's geography: ocean biomes outside the island mask (shallow near the
 * coast, deep offshore, temperature-varied), a beach ring at the waterline, and for land it delegates to the
 * <b>vanilla</b> biome provider so islands get the full natural variety of overworld biomes — remapping any
 * ocean/river biome that vanilla would place on our land to a sensible land biome. This keeps vanilla
 * surfaces, decorations and structures coherent with where land actually is.
 */
public final class CivilizationBiomeProvider extends BiomeProvider {

    private static final Set<Biome> WATER_BIOMES = Set.of(
            Biome.OCEAN, Biome.DEEP_OCEAN, Biome.COLD_OCEAN, Biome.DEEP_COLD_OCEAN,
            Biome.LUKEWARM_OCEAN, Biome.DEEP_LUKEWARM_OCEAN, Biome.WARM_OCEAN,
            Biome.FROZEN_OCEAN, Biome.DEEP_FROZEN_OCEAN, Biome.RIVER, Biome.FROZEN_RIVER);

    private static final List<Biome> OWN_BIOMES = List.of(
            Biome.OCEAN, Biome.DEEP_OCEAN, Biome.COLD_OCEAN, Biome.DEEP_COLD_OCEAN,
            Biome.LUKEWARM_OCEAN, Biome.DEEP_LUKEWARM_OCEAN, Biome.WARM_OCEAN,
            Biome.FROZEN_OCEAN, Biome.DEEP_FROZEN_OCEAN,
            Biome.BEACH, Biome.SNOWY_BEACH, Biome.STONY_SHORE,
            Biome.PLAINS, Biome.SNOWY_PLAINS, Biome.FOREST, Biome.DARK_FOREST,
            Biome.TAIGA, Biome.SNOWY_TAIGA, Biome.SAVANNA, Biome.JUNGLE, Biome.DESERT);

    private final CivilizationChunkGenerator generator;
    private final ConcurrentHashMap<UUID, BiomeProvider> vanillaCache = new ConcurrentHashMap<>();

    public CivilizationBiomeProvider(CivilizationChunkGenerator generator) {
        this.generator = generator;
    }

    @Override
    public Biome getBiome(WorldInfo world, int x, int y, int z) {
        TerrainSampler s = generator.sampler(world);
        int sea = s.config().waterLevel;
        double h = s.surfaceHeight(x, z);
        double temp = s.temperature(x, z);

        if (h < sea - 1) {
            double signed = s.signedCoastDistance(x, z);
            double offshore = Math.max(0.0, -signed);
            boolean deep = offshore > s.config().deepOceanDistance * 0.55 || h < sea - 30;
            if (temp < -0.55) return deep ? Biome.DEEP_FROZEN_OCEAN : Biome.FROZEN_OCEAN;
            if (temp < -0.20) return deep ? Biome.DEEP_COLD_OCEAN : Biome.COLD_OCEAN;
            if (temp > 0.55) return Biome.WARM_OCEAN; // no deep warm variant in vanilla
            if (temp > 0.20) return deep ? Biome.DEEP_LUKEWARM_OCEAN : Biome.LUKEWARM_OCEAN;
            return deep ? Biome.DEEP_OCEAN : Biome.OCEAN;
        }

        if (h <= sea + 2) {
            return temp < -0.35 ? Biome.SNOWY_BEACH : Biome.BEACH;
        }

        // Land: use the vanilla biome, but never leave an ocean/river biome sitting on our land.
        BiomeProvider vanilla = vanilla(world);
        if (vanilla != null) {
            Biome vb = vanilla.getBiome(world, x, y, z);
            if (vb != null && !WATER_BIOMES.contains(vb)) return vb;
        }
        return fallbackLand(temp, s.humidity(x, z));
    }

    @Override
    public List<Biome> getBiomes(WorldInfo world) {
        LinkedHashSet<Biome> set = new LinkedHashSet<>(OWN_BIOMES);
        BiomeProvider vanilla = vanilla(world);
        if (vanilla != null) {
            try {
                set.addAll(vanilla.getBiomes(world));
            } catch (Throwable ignored) {
                // some environments may not expose the vanilla list; our own set is a safe floor
            }
        }
        return new ArrayList<>(set);
    }

    private BiomeProvider vanilla(WorldInfo world) {
        return vanillaCache.computeIfAbsent(world.getUID(), id -> {
            try {
                return world.vanillaBiomeProvider();
            } catch (Throwable t) {
                return null;
            }
        });
    }

    /** Fallback land biome from broad climate noise, used only when vanilla would place water on our land. */
    private static Biome fallbackLand(double temp, double hum) {
        if (temp < -0.50) return hum < 0.0 ? Biome.SNOWY_PLAINS : Biome.SNOWY_TAIGA;
        if (temp < -0.10) return hum < -0.10 ? Biome.PLAINS : Biome.TAIGA;
        if (temp < 0.30) return hum < -0.20 ? Biome.PLAINS : (hum < 0.35 ? Biome.FOREST : Biome.DARK_FOREST);
        if (temp < 0.60) return hum < -0.10 ? Biome.SAVANNA : (hum < 0.40 ? Biome.PLAINS : Biome.JUNGLE);
        return hum < 0.10 ? Biome.DESERT : Biome.SAVANNA;
    }
}
