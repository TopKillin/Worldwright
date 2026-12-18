package com.example.worldwright.structure;

import com.example.worldwright.WorldwrightMod;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorType;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import javax.annotation.Nullable;
import java.util.function.Predicate;

/**
 * Leaves out every block of a faction's structure template that would go where something stands that Worldwright may
 * not replace (what a player built). Made only while building; it is never saved, so its codec carries nothing.
 */
public final class SpareBuilt extends StructureProcessor {
    public static final DeferredRegister<StructureProcessorType<?>> TYPES =
            DeferredRegister.create(Registries.STRUCTURE_PROCESSOR, WorldwrightMod.MODID);
    private static final DeferredHolder<StructureProcessorType<?>, StructureProcessorType<SpareBuilt>> TYPE =
            TYPES.register("spare_built", () -> () -> MapCodec.unit(() -> new SpareBuilt(pos -> true)));

    /** Whether the block at a world position may be replaced. */
    private final Predicate<BlockPos> mayReplace;

    SpareBuilt(Predicate<BlockPos> mayReplace) {
        this.mayReplace = mayReplace;
    }

    @Nullable
    @Override
    public StructureTemplate.StructureBlockInfo processBlock(LevelReader level, BlockPos offset, BlockPos pos,
                                                             StructureTemplate.StructureBlockInfo original,
                                                             StructureTemplate.StructureBlockInfo current,
                                                             StructurePlaceSettings settings) {
        return mayReplace.test(current.pos()) ? current : null;
    }

    @Override
    protected StructureProcessorType<?> getType() {
        return TYPE.get();
    }
}
