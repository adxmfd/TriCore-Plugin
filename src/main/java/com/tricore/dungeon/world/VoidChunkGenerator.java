package com.tricore.dungeon.world;

import org.bukkit.generator.ChunkGenerator;

/**
 * A do-nothing chunk generator: every chunk is empty air, so the dedicated {@code dungeon} world is a pure
 * void into which rooms are pasted (canon: {@code dungeons-design.md} §4). Under LOCK #1 the dungeon world is
 * auto-created with this generator by {@code DungeonModule} on enable if it does not exist — never a pre-made
 * checked-in world.
 *
 * <p>All the {@code shouldGenerate*} hooks are disabled so no terrain, caves, decoration, mobs, or structures
 * are ever produced; the base {@link ChunkGenerator} then leaves each chunk as air.
 */
public final class VoidChunkGenerator extends ChunkGenerator {

    @Override
    public boolean shouldGenerateNoise() {
        return false;
    }

    @Override
    public boolean shouldGenerateSurface() {
        return false;
    }

    @Override
    public boolean shouldGenerateCaves() {
        return false;
    }

    @Override
    public boolean shouldGenerateDecorations() {
        return false;
    }

    @Override
    public boolean shouldGenerateMobs() {
        return false;
    }

    @Override
    public boolean shouldGenerateStructures() {
        return false;
    }
}
