package com.example.worldwright.expansion;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import javax.annotation.Nullable;

/** What the ground is like at a spot, whether or not its chunks exist yet. Tests use their own. */
public interface Land {
    Holder<Biome> biome(int x, int z);

    /** The y of the first open block above the ground (or above water). */
    int surface(int x, int z);

    /** Whether the spot is under water. */
    boolean water(int x, int z);

    /**
     * The biome, perhaps without knowing the height first, so it can be cheaper than {@link #biome}. Searches use it
     * to decide which places are worth a closer look.
     */
    default Holder<Biome> roughBiome(int x, int z) {
        return biome(x, z);
    }

    /**
     * The nearest building the world made that a seat may stand beside (a structure in the
     * {@code worldwright:faction_seats} tag, such as an End city), within {@code chunks} chunks of a spot: its bounds,
     * or null if there is none.
     */
    @Nullable
    default BoundingBox seatStructure(int x, int z, int chunks) {
        return null;
    }
}
