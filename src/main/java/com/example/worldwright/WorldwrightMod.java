package com.example.worldwright;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import org.slf4j.Logger;

/**
 * Entry point of the mod. NeoForge creates this class once when the game starts.
 *
 * Where things live (M1, see the design doc "Worldwright M1: territory and factions design"):
 *  - faction/    the faction registry: ids, names, colors, enemies, fallen factions
 *  - territory/  cells, influence, the influence pass and control rules
 *  - anchor/     anchor tiers and states, conflict events, the core blocks, and capturing by holding an area
 *  - chronicle/  the history log, one JSON line per event
 *  - command/    /ww
 * Still to come: link/ (Mobwright and MagicSpellsNeo, both optional), client/ (border titles and the border overlay).
 */
@Mod(WorldwrightMod.MODID)
public class WorldwrightMod {
    public static final String MODID = "worldwright";
    public static final Logger LOGGER = LogUtils.getLogger();

    public WorldwrightMod(IEventBus modEventBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, WorldwrightConfig.SPEC);
        ModBlocks.BLOCKS.register(modEventBus);
        ModBlocks.ITEMS.register(modEventBus);
        ModAttachments.ATTACHMENT_TYPES.register(modEventBus);
    }
}
