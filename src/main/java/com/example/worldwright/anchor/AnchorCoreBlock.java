package com.example.worldwright.anchor;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The heart of an anchor. Placing it founds the anchor (see {@link AnchorCores}); right-clicking it tells you about it.
 * The anchor itself lives in the territory data, found by this block's position.
 */
public class AnchorCoreBlock extends Block {
    private final AnchorTier tier;

    public AnchorCoreBlock(AnchorTier tier, Properties properties) {
        super(properties);
        this.tier = tier;
    }

    public AnchorTier tier() { return tier; }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel server) player.displayClientMessage(AnchorCores.describe(server, pos), false);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (level instanceof ServerLevel server && !state.is(newState.getBlock())) AnchorCores.coreRemoved(server, pos, newState);
        super.onRemove(state, level, pos, newState, movedByPiston);
    }
}
