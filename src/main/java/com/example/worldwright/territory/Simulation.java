package com.example.worldwright.territory;

import com.example.worldwright.WorldwrightConfig;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.api.CellControlChangedEvent;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.expansion.FactionSettingsFiles;
import com.example.worldwright.expansion.FollowData;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.List;

/**
 * Once per pass interval: runs the influence pass in every territory dimension, writes the cells each faction
 * gained and lost to the chronicle, and removes factions that have been fallen for too long.
 */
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
        if (server.overworld() == null) return; // still loading, or a test server without worlds
        if (server.getTickCount() % SimRules.current().passInterval() != 0) return;
        for (ServerLevel level : server.getAllLevels()) {
            if (enabledIn(level)) runPass(level);
        }
        Territories.removeLongFallen(server);
    }

    @SubscribeEvent
    static void stopped(ServerStoppedEvent event) {
        paused = false;
    }

    /** Territory is on in the dimensions the config lists, and in every dimension a faction lives in or followed players into. */
    public static boolean enabledIn(ServerLevel level) {
        String id = level.dimension().location().toString();
        if (FactionSettingsFiles.namedDimensions().contains(id)) return true;
        if (level.getServer().overworld() != null && FollowData.get(level.getServer()).dimensions().contains(level.dimension())) return true;
        if (!WorldwrightConfig.SPEC.isLoaded()) return id.equals("minecraft:overworld");
        return WorldwrightConfig.DIMENSIONS.get().contains(id);
    }

    /** One pass in one dimension, now, with its gains and losses logged. */
    public static List<InfluencePass.ControlChange> runPass(ServerLevel level) {
        FactionRegistry registry = FactionRegistry.get(level.getServer());
        List<InfluencePass.ControlChange> changes = InfluencePass.run(TerritoryData.get(level), id -> {
            Faction faction = registry.get(id);
            return faction == null ? -1 : faction.index();
        }, level.getGameTime(), SimRules.current());
        logChanges(level, registry, changes);
        for (InfluencePass.ControlChange change : changes) {
            Faction from = registry.byIndex(change.from()), to = registry.byIndex(change.to());
            NeoForge.EVENT_BUS.post(new CellControlChangedEvent(level, change.cell(), from == null ? null : from.id(),
                    to == null ? null : to.id(), change.contested()));
        }
        return changes;
    }

    /** One entry per faction per pass: "gained 6 cells", not six entries. Becoming contested is not a change of hands. */
    private static void logChanges(ServerLevel level, FactionRegistry registry, List<InfluencePass.ControlChange> changes) {
        Int2ObjectMap<LongArrayList> gained = new Int2ObjectLinkedOpenHashMap<>();
        Int2ObjectMap<LongArrayList> lost = new Int2ObjectLinkedOpenHashMap<>();
        for (InfluencePass.ControlChange change : changes) {
            if (change.from() == change.to()) continue;
            if (change.to() != Cell.NOBODY) gained.computeIfAbsent(change.to(), k -> new LongArrayList()).add(change.cell());
            if (change.from() != Cell.NOBODY) lost.computeIfAbsent(change.from(), k -> new LongArrayList()).add(change.cell());
        }
        write(level, registry, gained, Chronicle.CELLS_GAINED);
        write(level, registry, lost, Chronicle.CELLS_LOST);
    }

    private static void write(ServerLevel level, FactionRegistry registry, Int2ObjectMap<LongArrayList> byFaction, String type) {
        for (Int2ObjectMap.Entry<LongArrayList> entry : byFaction.int2ObjectEntrySet()) {
            Faction faction = registry.byIndex(entry.getIntKey());
            if (faction == null) continue;
            Chronicle.write(level, Chronicle.entry(level, type).faction(faction.id())
                    .cells(entry.getValue().toLongArray()).cause(Chronicle.SIM));
        }
    }
}
