package com.example.worldwright.structure;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.common.Tags;

/**
 * Telling the land as the world made it from what someone built. Worldwright clears and levels only natural blocks;
 * anything else counts as built by a player and is never replaced.
 */
public final class Ground {
    /** How far down from the top of a column to look for the ground. */
    static final int SCAN = 48;

    private Ground() {}

    /** Whether the world made this block: ground, stone, plants, water, and trees (by their unplaced leaves). */
    public static boolean natural(Level level, BlockPos pos, BlockState state) {
        if (state.isAir() || !state.getFluidState().isEmpty() && state.getBlock() == state.getFluidState().createLegacyBlock().getBlock()) return true;
        if (state.is(BlockTags.LEAVES)) return !state.hasProperty(LeavesBlock.PERSISTENT) || !state.getValue(LeavesBlock.PERSISTENT);
        if (state.is(BlockTags.LOGS)) return treeLog(level, pos);
        if (state.is(BlockTags.CROPS) || state.is(Blocks.FARMLAND) || state.is(Blocks.DIRT_PATH)) return false;
        if (state.canBeReplaced()) return true; // grass, flowers, snow layers, vines
        return state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.BASE_STONE_NETHER) || state.is(BlockTags.TERRACOTTA) || state.is(BlockTags.SNOW)
                || state.is(BlockTags.ICE) || state.is(Tags.Blocks.ORES) || state.is(Tags.Blocks.GRAVELS)
                || state.is(BlockTags.FLOWERS) || state.is(BlockTags.SAPLINGS) || state.is(BlockTags.CORALS)
                || state.is(BlockTags.CORAL_BLOCKS) || state.is(BlockTags.REPLACEABLE_BY_TREES)
                || state.is(Blocks.SANDSTONE) || state.is(Blocks.RED_SANDSTONE) || state.is(Blocks.CLAY)
                || state.is(Blocks.CALCITE) || state.is(Blocks.DRIPSTONE_BLOCK) || state.is(Blocks.POINTED_DRIPSTONE)
                || state.is(Blocks.AMETHYST_BLOCK) || state.is(Blocks.BUDDING_AMETHYST) || state.is(Blocks.OBSIDIAN)
                || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.CACTUS)
                || state.is(Blocks.SUGAR_CANE) || state.is(Blocks.BAMBOO) || state.is(Blocks.PUMPKIN) || state.is(Blocks.MELON)
                || state.is(Blocks.BROWN_MUSHROOM_BLOCK) || state.is(Blocks.RED_MUSHROOM_BLOCK) || state.is(Blocks.MUSHROOM_STEM)
                || state.is(Blocks.BEE_NEST) || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.MOSS_CARPET)
                || state.is(Blocks.BIG_DRIPLEAF) || state.is(Blocks.BIG_DRIPLEAF_STEM) || state.is(Blocks.COCOA)
                || state.is(Blocks.MANGROVE_ROOTS) || state.is(Blocks.MUDDY_MANGROVE_ROOTS) || state.is(Blocks.KELP)
                || state.is(Blocks.KELP_PLANT) || state.is(Blocks.SEA_PICKLE) || state.is(Blocks.LILY_PAD)
                // The Nether's and the End's own land.
                || state.is(BlockTags.NYLIUM) || state.is(BlockTags.WART_BLOCKS) || state.is(Blocks.SOUL_SAND)
                || state.is(Blocks.SOUL_SOIL) || state.is(Blocks.GLOWSTONE) || state.is(Blocks.SHROOMLIGHT)
                || state.is(Blocks.BONE_BLOCK) || state.is(Blocks.ANCIENT_DEBRIS) || state.is(Blocks.NETHER_GOLD_ORE)
                || state.is(Blocks.NETHER_QUARTZ_ORE) || state.is(Blocks.WEEPING_VINES) || state.is(Blocks.WEEPING_VINES_PLANT)
                || state.is(Blocks.TWISTING_VINES) || state.is(Blocks.TWISTING_VINES_PLANT) || state.is(Blocks.CRIMSON_FUNGUS)
                || state.is(Blocks.WARPED_FUNGUS) || state.is(Blocks.CRIMSON_ROOTS) || state.is(Blocks.WARPED_ROOTS)
                || state.is(Blocks.NETHER_SPROUTS) || state.is(Blocks.END_STONE) || state.is(Blocks.CHORUS_PLANT)
                || state.is(Blocks.CHORUS_FLOWER);
    }

    /**
     * A log is part of a tree if leaves the world grew (not placed) are near the top of its trunk; a Nether stem if wart
     * blocks or shroomlights are. Logs a player placed
     * have none, or only leaves a player placed.
     */
    static boolean treeLog(Level level, BlockPos pos) {
        BlockPos.MutableBlockPos top = pos.mutable();
        for (int i = 0; i < 32 && level.getBlockState(top.above()).is(BlockTags.LOGS); i++) top.move(Direction.UP);
        BlockPos.MutableBlockPos near = new BlockPos.MutableBlockPos();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    BlockState state = level.getBlockState(near.setWithOffset(top, dx, dy, dz));
                    if (state.is(BlockTags.LEAVES) && state.hasProperty(LeavesBlock.PERSISTENT) && !state.getValue(LeavesBlock.PERSISTENT))
                        return true;
                    if (state.is(BlockTags.WART_BLOCKS) || state.is(Blocks.SHROOMLIGHT)) return true;
                }
            }
        }
        return false;
    }

    /** Ground: natural, solid and not part of a tree or a plant. */
    static boolean ground(Level level, BlockPos pos, BlockState state) {
        return !state.is(BlockTags.LOGS) && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.WART_BLOCKS)
                && !state.is(Blocks.SHROOMLIGHT) && !state.canBeReplaced()
                && state.getFluidState().isEmpty() && state.isCollisionShapeFullBlock(level, pos) && natural(level, pos, state);
    }

    /**
     * One column of land, from the top down.
     *
     * @param ground the height of its ground block, or {@code Integer.MIN_VALUE} if none was found
     * @param water  whether water stands over the ground
     * @param built  whether something a player built is in it, above the ground
     */
    record Column(int ground, boolean water, boolean built) {}

    /**
     * The column at x, z. Under a ceiling, the one around the floor nearest {@code near}; with open sky, from the top.
     */
    static Column column(Level level, int x, int z, int near) {
        int top;
        if (Floors.hasCeiling(level)) {
            int floor = Floors.floor(level, x, z, near, 2);
            if (floor == Floors.NONE) return new Column(Integer.MIN_VALUE, false, false);
            // From the air over it, so what stands on the floor is seen too.
            top = floor + 2;
        } else {
            top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
        }
        boolean water = false, built = false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, top, z);
        for (int y = top; y > top - SCAN && y >= level.getMinBuildHeight(); y--) {
            pos.setY(y);
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            if (!state.getFluidState().isEmpty()) {
                water = true;
                if (!natural(level, pos, state)) built = true;
                continue;
            }
            if (!natural(level, pos, state)) {
                built = true;
                continue;
            }
            if (ground(level, pos, state)) return new Column(y, water, built);
        }
        return new Column(Integer.MIN_VALUE, water, built);
    }
}
