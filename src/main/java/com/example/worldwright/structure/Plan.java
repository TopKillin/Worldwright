package com.example.worldwright.structure;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What one layer of a structure does, in blocks relative to its core (0, 0, 0), which stands on the floor (y 0): the
 * ground it clears and levels, and the blocks it places. Layers of each tier fit around the one before, so a tier's
 * structure is its own layer and all the smaller tiers' layers.
 */
public final class Plan {
    /**
     * A square ring of columns, by distance from the core (the larger of |x| and |z|): from {@code inner} (not included)
     * to {@code outer}, cleared from the floor up to {@code height}. An inner of -1 includes the core's own column.
     */
    public record Ring(int inner, int outer, int height) {
        public boolean contains(int x, int z) {
            int d = Math.max(Math.abs(x), Math.abs(z));
            return d > inner && d <= outer;
        }
    }

    final List<Ring> rings = new ArrayList<>();
    /** Placed in this order: walls before what hangs on them. */
    final Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
    /**
     * Whether blocks of the camp that stood here may be replaced: the capital's keep stands where the camp was.
     * Only blocks a camp is made of count, never a player's.
     */
    boolean replacesCamp;

    Plan clear(int inner, int outer, int height) {
        rings.add(new Ring(inner, outer, height));
        return this;
    }

    Plan set(int x, int y, int z, BlockState state) {
        blocks.put(new BlockPos(x, y, z), state);
        return this;
    }

    public List<Ring> rings() { return rings; }
    public Map<BlockPos, BlockState> blocks() { return blocks; }
}
