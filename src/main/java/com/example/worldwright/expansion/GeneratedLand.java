package com.example.worldwright.expansion;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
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
 * <p>
 * Asking the generator is slow (a few milliseconds a column), so each column is asked about once and remembered.
 * Make a new one for each search: what it remembers isn't updated when the world changes.
 */
public final class GeneratedLand implements Land {
    /** In {@link #wet}: not looked at yet. */
    private static final int UNKNOWN = -1;

    private final ServerLevel level;
    private final ChunkGenerator generator;
    private final RandomState random;
    private final Long2IntOpenHashMap surfaces = new Long2IntOpenHashMap();
    private final Long2IntOpenHashMap wet = new Long2IntOpenHashMap();
    private final Long2ObjectOpenHashMap<Holder<Biome>> biomes = new Long2ObjectOpenHashMap<>();

    public GeneratedLand(ServerLevel level) {
        this.level = level;
        this.generator = level.getChunkSource().getGenerator();
        this.random = level.getChunkSource().randomState();
        surfaces.defaultReturnValue(Integer.MIN_VALUE);
        wet.defaultReturnValue(UNKNOWN);
    }

    private static long key(int x, int z) {
        return (long) x << 32 | (z & 0xFFFFFFFFL);
    }

    private boolean loaded(int x, int z) {
        return level.hasChunk(x >> 4, z >> 4);
    }

    @Override
    public Holder<Biome> biome(int x, int z) {
        long key = key(x, z);
        Holder<Biome> biome = biomes.get(key);
        if (biome == null) {
            int y = surface(x, z);
            biome = loaded(x, z) ? level.getBiome(new BlockPos(x, y, z)) : level.getUncachedNoiseBiome(x >> 2, y >> 2, z >> 2);
            biomes.put(key, biome);
        }
        return biome;
    }

    @Override
    public Holder<Biome> roughBiome(int x, int z) {
        long key = key(x, z);
        Holder<Biome> known = biomes.get(key);
        if (known != null) return known;
        if (loaded(x, z)) return biome(x, z);
        // Without the height: the biome at sea level, which is the surface biome nearly everywhere.
        int y = generator.getSeaLevel();
        return level.getUncachedNoiseBiome(x >> 2, y >> 2, z >> 2);
    }

    @Override
    public int surface(int x, int z) {
        long key = key(x, z);
        int surface = surfaces.get(key);
        if (surface == Integer.MIN_VALUE) {
            surface = loaded(x, z) ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)
                    : generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, random);
            surfaces.put(key, surface);
        }
        return surface;
    }

    @Override
    public boolean water(int x, int z) {
        long key = key(x, z);
        int known = wet.get(key);
        if (known != UNKNOWN) return known == 1;
        boolean water;
        if (loaded(x, z)) {
            int top = surface(x, z);
            water = !level.getFluidState(new BlockPos(x, top - 1, z)).isEmpty();
        } else {
            // Only solid ground counts for the ocean floor, so a gap between the two is water. Before features, water
            // only stands up to sea level, so higher ground needn't be asked about twice.
            int surface = surface(x, z);
            water = surface <= generator.getSeaLevel() + 1
                    && surface > generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
        }
        wet.put(key, water ? 1 : 0);
        return water;
    }
}
