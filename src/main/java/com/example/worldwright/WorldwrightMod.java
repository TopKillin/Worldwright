package com.example.worldwright;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Entry point of the mod. NeoForge creates this class once when the game starts.
 *
 * Where things will live (M1, see the design doc "Worldwright M1: territory and factions design"):
 *  - faction/    the faction registry: ids, names, colors, enemies, fallen factions
 *  - territory/  cells, influence, the influence pass and control rules
 *  - anchor/     anchor core blocks, tiers, states, and raid / capture / raze / reclaim
 *  - chronicle/  the history log, one JSON line per event
 *  - command/    /ww
 *  - link/       working together with Mobwright and MagicSpellsNeo, both optional
 *  - client/     border titles and the border overlay (only used on the player's side)
 */
@Mod(WorldwrightMod.MODID)
public class WorldwrightMod {
    public static final String MODID = "worldwright";
    public static final Logger LOGGER = LogUtils.getLogger();

    public WorldwrightMod(IEventBus modEventBus) {
        LOGGER.info("Worldwright loaded");
    }
}
