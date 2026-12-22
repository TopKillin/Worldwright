package com.example.worldwright.structure;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.IntPredicate;

/**
 * Floors under a ceiling. In a dimension with a roof, like the Nether, the heightmap finds the roof, so the ground is
 * found by looking down the column for a solid block with open air above it, above the lava sea, nearest a given height.
 * Dimensions with open sky use the heightmap as before; these helpers say which a dimension is.
 */
public final class Floors {
    /** Not found. */
    public static final int NONE = Integer.MIN_VALUE;
    /** Open blocks a floor needs above it to found an anchor or build on. */
    public static final int HEADROOM = 4;
    /** The height floors are preferred near when there is nothing nearer to go by. */
    public static final int PREFERRED = 64;
    /** The Nether's lava sea, for a client that can't ask the world generator. */
    static final int NETHER_SEA = 32;

    private Floors() {}

    public static boolean hasCeiling(Level level) {
        return level.dimensionType().hasCeiling();
    }

    /**
     * The floor nearest {@code near}: the y of a solid block with {@code headroom} open blocks above it, above
     * {@code lowest} and below {@code max}. On a tie the higher one. {@link #NONE} if there is none.
     */
    public static int pick(IntPredicate solid, IntPredicate open, int min, int max, int lowest, int near, int headroom) {
        int best = NONE;
        int clear = 0; // open blocks counted going down, just above y
        for (int y = max; y >= min; y--) {
            if (open.test(y)) {
                clear++;
                continue;
            }
            if (clear >= headroom && y > lowest && solid.test(y)
                    && (best == NONE || Math.abs(y - near) < Math.abs(best - near))) best = y;
            clear = 0;
        }
        return best;
    }

    /**
     * The floor nearest {@code near} in a loaded column of a dimension with a ceiling, above its lava (or water) sea.
     * {@link #NONE} if there is none.
     */
    public static int floor(Level level, int x, int z, int near, int headroom) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, 0, z);
        int min = level.getMinBuildHeight();
        // The roof sits at the top of the logical height; floors are under it.
        int max = Math.min(level.getMaxBuildHeight(), min + level.dimensionType().logicalHeight()) - 1;
        return pick(y -> solid(level, pos.setY(y)), y -> open(level, pos.setY(y)), min, max, seaLevel(level), near, headroom);
    }

    /**
     * The height of the dimension's sea (the Nether's lava): the world generator's, since {@code Level.getSeaLevel()} is
     * the Overworld's everywhere. A client has no generator, so it goes by the dimension.
     */
    public static int seaLevel(Level level) {
        if (level instanceof ServerLevel server) return server.getChunkSource().getGenerator().getSeaLevel();
        return level.dimension() == Level.NETHER ? NETHER_SEA : level.getMinBuildHeight();
    }

    /** Something to stand on: a full block, not fluid, not a tree's crown. */
    public static boolean solid(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.WART_BLOCKS)
                && state.isCollisionShapeFullBlock(level, pos);
    }

    /** Room to stand in: no full block and no fluid. */
    public static boolean open(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && !state.isCollisionShapeFullBlock(level, pos);
    }

    /** For land not generated yet: a block of the generator's bare column (stone, fluid or air). */
    public static boolean solid(BlockState state) {
        return !state.isAir() && state.getFluidState().isEmpty();
    }

    public static boolean open(BlockState state) {
        return state.isAir();
    }
}
