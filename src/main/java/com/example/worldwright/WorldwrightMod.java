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
 *  - anchor/     anchor tiers and states (later: core blocks, and raid / capture / raze / reclaim)
 *  - command/    /ww
 * Still to come: chronicle/ (the history log), link/ (Mobwright and MagicSpellsNeo, both optional),
 * client/ (border titles and the border overlay).
 */
@Mod(WorldwrightMod.MODID)
public class WorldwrightMod {
    public static final String MODID = "worldwright";
    public static final Logger LOGGER = LogUtils.getLogger();

    public WorldwrightMod(IEventBus modEventBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, WorldwrightConfig.SPEC);
    }
}
