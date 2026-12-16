package com.example.worldwright.territory;

import com.example.worldwright.WorldwrightConfig;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.List;

/** Runs the influence pass in every territory dimension, once per pass interval. */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class Simulation {
    /** Set by /ww sim pause. Not saved: a restart always resumes. */
    private static boolean paused;

    private Simulation() {}

    public static boolean paused() { return paused; }
    public static void setPaused(boolean value) { paused = value; }

    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        if (paused) return;
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % SimRules.current().passInterval() != 0) return;
        for (ServerLevel level : server.getAllLevels()) {
            if (enabledIn(level)) runPass(level);
        }
    }

    @SubscribeEvent
    static void stopped(ServerStoppedEvent event) {
        paused = false;
    }

    public static boolean enabledIn(ServerLevel level) {
        String id = level.dimension().location().toString();
        if (!WorldwrightConfig.SPEC.isLoaded()) return id.equals("minecraft:overworld");
        return WorldwrightConfig.DIMENSIONS.get().contains(id);
    }

    /** One pass in one dimension, now. */
    public static List<InfluencePass.ControlChange> runPass(ServerLevel level) {
        FactionRegistry registry = FactionRegistry.get(level.getServer());
        return InfluencePass.run(TerritoryData.get(level), id -> {
            Faction faction = registry.get(id);
            return faction == null ? -1 : faction.index();
        }, level.getGameTime(), SimRules.current());
    }
}
