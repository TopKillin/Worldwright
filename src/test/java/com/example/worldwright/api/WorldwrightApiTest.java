package com.example.worldwright.api;

import com.example.worldwright.TestWorld;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.link.MobwrightLink;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.Territories;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(EphemeralTestServerProvider.class)
class WorldwrightApiTest {

    @Test
    void readActAndHearAboutIt(MinecraftServer server) {
        List<String> anchorEvents = new ArrayList<>();
        List<CellControlChangedEvent> cellEvents = new ArrayList<>();
        Consumer<AnchorStateChangedEvent> onAnchor = e -> anchorEvents.add(e.type() + " " + e.faction() + " " + e.from());
        Consumer<CellControlChangedEvent> onCell = cellEvents::add;
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, AnchorStateChangedEvent.class, onAnchor);
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, CellControlChangedEvent.class, onCell);
        try {
            TestWorld.run(server, () -> {
                ServerLevel level = server.overworld();
                Faction red = Territories.createFaction(server, "api_red", "Api Red", Chronicle.COMMAND);
                Faction blue = Territories.createFaction(server, "api_blue", "Api Blue", Chronicle.COMMAND);
                FactionRegistry.get(server).setEnemies(red, blue, true);
                BlockPos pos = new BlockPos(-40000, 70, -40000);

                // Nothing here yet.
                assertNull(WorldwrightApi.owner(level, pos));
                assertEquals(0, WorldwrightApi.influence(level, pos, "api_red"));
                assertNotNull(WorldwrightApi.addInfluence(level, pos, "no_such_faction", 10));

                // Influence alone, then a pass, gives control.
                assertNull(WorldwrightApi.addInfluence(level, pos, "api_red", 60));
                assertNull(WorldwrightApi.addInfluence(level, pos, "api_red", 60));
                assertEquals(100, WorldwrightApi.influence(level, pos, "api_red"), "kept at 100");
                Simulation.runPass(level);
                assertEquals("api_red", WorldwrightApi.owner(level, pos));
                long cell = TerritoryData.get(level).cellOf(pos);
                assertTrue(cellEvents.stream().anyMatch(e -> e.cell() == cell && "api_red".equals(e.to()) && e.from() == null));

                // Anchors, by id.
                String id = Conflicts.found(level, pos, "Api Keep", red, AnchorTier.CAMP, false, Chronicle.COMMAND).id();
                assertEquals(List.of(id), WorldwrightApi.anchorsOf(level, "api_red"));
                assertEquals(id, WorldwrightApi.nearestAnchor(level, pos.offset(3, 0, 3), 16));
                assertNull(WorldwrightApi.raid(level, id, "api_blue", "test"));
                assertNotNull(WorldwrightApi.capture(level, id, "api_red", "test"), "already theirs");
                assertNull(WorldwrightApi.capture(level, id, "api_blue", "test"));
                assertNull(WorldwrightApi.raze(level, id, "api_red", "test"));
                assertNull(WorldwrightApi.reclaim(level, id, "api_red", "test"));
                assertNotNull(WorldwrightApi.raid(level, "no_such_anchor", null, "test"));

                assertEquals(List.of("found api_red null", "raid api_blue api_red", "capture api_blue api_red",
                        "raze api_red api_blue", "reclaim api_red null"), anchorEvents);

                Conflicts.remove(level, TerritoryData.get(level).anchor(id), Chronicle.COMMAND);
                assertEquals("anchor_removed null api_red", anchorEvents.getLast());
                Territories.removeFaction(server, red);
                Territories.removeFaction(server, blue);
            });
        } finally {
            NeoForge.EVENT_BUS.unregister(onAnchor);
            NeoForge.EVENT_BUS.unregister(onCell);
        }
    }

    @Test
    void withoutMobwrightTheLinkStaysOut(MinecraftServer server) {
        TestWorld.run(server, () -> {
            assertFalse(MobwrightLink.isAvailable());
            assertEquals(0, MobwrightLink.importFactions(server));
            Faction faction = Territories.createFaction(server, "api_plain", "Plain", Chronicle.COMMAND);
            assertNull(MobwrightLink.standing(FakePlayerFactory.getMinecraft(server.overworld()), faction), "no standing without Mobwright");
            Territories.removeFaction(server, faction);
        });
    }
}
