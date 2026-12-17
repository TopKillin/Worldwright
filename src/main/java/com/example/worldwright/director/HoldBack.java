package com.example.worldwright.director;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.link.MobwrightLink;
import com.example.worldwright.territory.Cell;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.util.function.BiPredicate;

/**
 * Keeps hostile mobs from spawning by themselves in land a faction holds, so that what you meet there is the
 * faction's own guards and patrols. Only natural spawns: structure spawners, Mobwright spawners, commands and the
 * director itself aren't affected, and neither are animals, contested cells or unowned land.
 *
 * The game's own spawns are refused here; Mobwright's natural spawn rules ask {@link #holdsBack} through its spawn
 * guards, when its version has them.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class HoldBack {
    /** One instance, so adding it to Mobwright twice does nothing. */
    private static final BiPredicate<ServerLevel, BlockPos> GUARD = HoldBack::holdsBack;

    private HoldBack() {}

    /** Whether hostile mobs are held back here: the cell has an owner that hasn't fallen, and isn't contested. */
    public static boolean holdsBack(ServerLevel level, BlockPos pos) {
        if (!DirectorRules.current().holdBackMonsters() || !Simulation.enabledIn(level)) return false;
        Cell cell = TerritoryData.get(level).cellAt(pos);
        if (cell == null || cell.contested() || cell.controller() == Cell.NOBODY) return false;
        Faction owner = FactionRegistry.get(level.getServer()).byIndex(cell.controller());
        return owner != null && !owner.isFallen();
    }

    @SubscribeEvent
    static void placement(MobSpawnEvent.SpawnPlacementCheck event) {
        if (event.getSpawnType() != MobSpawnType.NATURAL || event.getEntityType().getCategory() != MobCategory.MONSTER) return;
        if (holdsBack(event.getLevel().getLevel(), event.getPos())) event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
    }

    @SubscribeEvent
    static void started(ServerStartedEvent event) {
        if (!MobwrightLink.isAvailable()) return;
        if (MobwrightLink.addSpawnGuard(GUARD))
            WorldwrightMod.LOGGER.info("Mobwright's natural hostile spawns hold back in owned land");
        else
            WorldwrightMod.LOGGER.info("This Mobwright version can't hold back its own spawns; only the game's own spawns hold back in owned land");
    }
}
