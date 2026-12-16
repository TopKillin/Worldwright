package com.example.worldwright;

import com.example.worldwright.anchor.AnchorCoreBlock;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.RuinedCoreBlock;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.EnumMap;
import java.util.Map;

/** The anchor core blocks (one per tier), their items, and the ruin a razed core leaves behind. */
@EventBusSubscriber(modid = WorldwrightMod.MODID, bus = EventBusSubscriber.Bus.MOD)
public final class ModBlocks {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(WorldwrightMod.MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(WorldwrightMod.MODID);

    public static final Map<AnchorTier, DeferredBlock<AnchorCoreBlock>> CORES = new EnumMap<>(AnchorTier.class);
    public static final Map<AnchorTier, DeferredItem<BlockItem>> CORE_ITEMS = new EnumMap<>(AnchorTier.class);

    static {
        for (AnchorTier tier : AnchorTier.values()) {
            // Bigger anchors are tougher to break. Explosions and pistons can't touch them: only a player breaking one razes it.
            float strength = 3 + tier.ordinal() * 1.5f;
            DeferredBlock<AnchorCoreBlock> block = BLOCKS.register(tier.id() + "_core", () -> new AnchorCoreBlock(tier,
                    BlockBehaviour.Properties.of().mapColor(MapColor.STONE).strength(strength, 1200).requiresCorrectToolForDrops()
                            .sound(SoundType.LODESTONE).pushReaction(PushReaction.BLOCK)));
            CORES.put(tier, block);
            Rarity rarity = tier == AnchorTier.CAPITAL ? Rarity.EPIC : tier == AnchorTier.FORTRESS ? Rarity.RARE
                    : tier == AnchorTier.VILLAGE ? Rarity.UNCOMMON : Rarity.COMMON;
            CORE_ITEMS.put(tier, ITEMS.registerSimpleBlockItem(block, new Item.Properties().stacksTo(16).rarity(rarity)));
        }
    }

    /** What a razed core turns into. Drops nothing; a core item used on it reclaims the ruin. */
    public static final DeferredBlock<RuinedCoreBlock> RUINED_CORE = BLOCKS.register("ruined_core", () -> new RuinedCoreBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_GRAY).strength(2, 6).sound(SoundType.LODESTONE)
                    .pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> RUINED_CORE_ITEM = ITEMS.registerSimpleBlockItem(RUINED_CORE);

    private ModBlocks() {}

    @SubscribeEvent
    static void addToCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            for (AnchorTier tier : AnchorTier.values()) event.accept(CORE_ITEMS.get(tier));
        }
    }
}
