package com.example.worldwright.expansion;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * The real land of a world. Where chunks have been generated it reads them, and where they haven't it asks the
 * world generator what will be there, without generating anything.
 */
public final class GeneratedLand implements Land {
    private final ServerLevel level;
    private final ChunkGenerator generator;
    private final RandomState random;

    public GeneratedLand(ServerLevel level) {
        this.level = level;
        this.generator = level.getChunkSource().getGenerator();
        this.random = level.getChunkSource().randomState();
    }

    private boolean loaded(int x, int z) {
        return level.hasChunk(x >> 4, z >> 4);
    }

    @Override
    public Holder<Biome> biome(int x, int z) {
        int y = surface(x, z);
        if (loaded(x, z)) return level.getBiome(new BlockPos(x, y, z));
        return level.getUncachedNoiseBiome(x >> 2, y >> 2, z >> 2);
    }

    @Override
    public int surface(int x, int z) {
        if (loaded(x, z)) return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        return generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, random);
    }

    @Override
    public boolean water(int x, int z) {
        if (loaded(x, z)) {
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            return !level.getFluidState(new BlockPos(x, top - 1, z)).isEmpty();
        }
        // Only solid ground counts for the ocean floor, so a gap between the two is water.
        return generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, random)
                > generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
    }
}
