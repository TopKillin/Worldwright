package com.example.worldwright.expansion;

import com.example.worldwright.TestWorld;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.Territories;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Factions following players through portals, and End factions waiting for the dragon. On made-up flat land. */
@ExtendWith(EphemeralTestServerProvider.class)
class PortalFollowingTest {
    private static final BlockPos CENTER = new BlockPos(-112032, 64, 112032);
    /** Where a portal at {@link #CENTER} would lead in the Nether. */
    private static final BlockPos NETHER_SIDE = new BlockPos(-14004, 64, 14004);

    private record Flat(Holder<Biome> biome) implements Land {
        @Override public Holder<Biome> biome(int x, int z) { return biome; }
        @Override public int surface(int x, int z) { return 64; }
        @Override public boolean water(int x, int z) { return false; }
    }

    private static Land flat(ServerLevel level) {
        return new Flat(level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.NETHER_WASTES));
    }

    private static List<Anchor> owned(ServerLevel level, Faction faction) {
        return TerritoryData.get(level).anchors().stream().filter(anchor -> faction.id().equals(anchor.owner())).toList();
    }

    private interface Body {
        void run(ServerLevel overworld, ServerLevel nether, Faction faction, Anchor camp) throws Exception;
    }

    /** An Overworld faction with the given settings and one full camp at {@link #CENTER}, removed afterwards. */
    private static void withFaction(MinecraftServer server, String id, FactionSettings settings, Body body) {
        TestWorld.run(server, () -> {
            ServerLevel overworld = server.overworld(), nether = server.getLevel(Level.NETHER);
            assertNotNull(nether);
            Faction faction = Territories.createFaction(server, id, id, Chronicle.COMMAND);
            FactionSettingsFiles.override(faction.id(), settings);
            try {
                Anchor camp = Conflicts.found(overworld, CENTER, "home camp", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
                TerritoryData.get(overworld).setStrength(camp, AnchorTier.CAMP.maxStrength);
                Simulation.runPass(overworld);
                body.run(overworld, nether, faction, camp);
            } finally {
                for (ServerLevel level : List.of(overworld, nether))
                    for (Anchor anchor : owned(level, faction)) Conflicts.remove(level, anchor, Chronicle.COMMAND);
                FactionSettingsFiles.override(faction.id(), null);
                Territories.removeFaction(server, faction);
            }
        });
    }

    @Test
    void settingsSayWhetherAFactionFollowsPortals() {
        List<String> problems = new ArrayList<>();
        assertFalse(FactionSettings.parse("{}", problems).followsPortals(), "off unless asked for");
        assertTrue(FactionSettings.parse("{\"follows_portals\": true}", problems).followsPortals());
        assertTrue(problems.isEmpty(), problems.toString());
        assertFalse(FactionSettings.parse("{\"follows_portals\": \"yes\"}", problems).followsPortals());
        assertEquals(1, problems.size(), problems.toString());
    }

    @Test
    void aFactionFollowsPlayersThroughAPortalOnlyWhenAsked(MinecraftServer server) {
        withFaction(server, "follow_no", FactionSettings.DEFAULT, (overworld, nether, faction, camp) -> {
            assertNull(PortalFollowing.follow(server, Level.OVERWORLD, CENTER, Level.NETHER, NETHER_SIDE));
            assertFalse(FollowData.get(server).follows(faction.id(), Level.NETHER));
        });
    }

    @Test
    void aFollowingFactionFoundsACampNearWherePlayersCameOut(MinecraftServer server) {
        withFaction(server, "follow_yes", FactionSettings.DEFAULT.withFollowsPortals(true), (overworld, nether, faction, camp) -> {
            // Leaving from outside its land: no one follows.
            assertNull(PortalFollowing.follow(server, Level.OVERWORLD, CENTER.offset(4000, 0, 0), Level.NETHER, NETHER_SIDE));

            assertSame(faction, PortalFollowing.follow(server, Level.OVERWORLD, CENTER, Level.NETHER, NETHER_SIDE));
            assertTrue(Simulation.enabledIn(nether), "territory runs where a faction followed players");
            assertTrue(PortalFollowing.livesIn(server, faction, Level.NETHER));

            float before = TerritoryData.get(overworld).anchor(camp.id()).strength();
            Expansion.Outcome outcome = Expansion.turn(nether, faction, flat(nether));
            assertEquals(Expansion.Kind.FOUND, outcome.kind(), outcome.note());
            List<Anchor> there = owned(nether, faction);
            assertEquals(1, there.size());
            double distance = Sites.horizontal(NETHER_SIDE, there.getFirst().pos());
            assertTrue(distance >= PortalFollowing.NEAR - 20 && distance <= PortalFollowing.FAR + 20, "distance " + distance);
            assertTrue(TerritoryData.get(overworld).anchor(camp.id()).strength() < before, "paid for from the Overworld");
            assertNull(FollowData.get(server).lead(faction.id(), Level.NETHER).pos(), "the lead is used up");

            // A second trip doesn't send it again: it holds land there now.
            assertNull(PortalFollowing.follow(server, Level.OVERWORLD, CENTER, Level.NETHER, NETHER_SIDE.offset(500, 0, 0)));

            // Once its camp there is gone, it leaves the Nether alone.
            Conflicts.remove(nether, there.getFirst(), Chronicle.COMMAND);
            Expansion.Outcome after = Expansion.turn(nether, faction, flat(nether));
            assertNull(after.kind());
            assertTrue(after.note().contains("stops following"), after.note());
            assertFalse(FollowData.get(server).follows(faction.id(), Level.NETHER));
            assertFalse(Simulation.enabledIn(nether), "off again");
        });
    }

    @Test
    void nothingFollowsIntoTheEndsMiddle(MinecraftServer server) {
        withFaction(server, "follow_end", FactionSettings.DEFAULT.withFollowsPortals(true), (overworld, nether, faction, camp) -> {
            DragonWait.pretendKilled(true);
            try {
                assertNull(PortalFollowing.follow(server, Level.OVERWORLD, CENTER, Level.END, new BlockPos(100, 49, 0)));
            } finally {
                DragonWait.pretendKilled(null);
            }
        });
    }

    @Test
    void endFactionsWaitForTheDragon(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel end = server.getLevel(Level.END);
            assertNotNull(end, "the test server has an End");
            assertFalse(DragonWait.waits(server.overworld()));
            Faction faction = Territories.createFaction(server, "dragon_wait", "dragon_wait", Chronicle.COMMAND);
            FactionSettingsFiles.override(faction.id(), FactionSettings.DEFAULT.withDimensions(List.of(Level.END)));
            try {
                DragonWait.pretendKilled(false);
                assertTrue(DragonWait.waits(end));
                // The seat comes at once: out on the islands, where nobody gets before the dragon is dead.
                List<Anchor> founded = Seats.seatAll(server, PortalFollowingTest::flat, Integer.MAX_VALUE);
                assertTrue(founded.stream().anyMatch(seat -> faction.id().equals(seat.owner())), "a seat from the start");
                Anchor seat = owned(end, faction).getFirst();
                assertFalse(Sites.keptClear(end, seat.pos()), "out of the middle");
                TerritoryData.get(end).setStrength(seat, AnchorTier.VILLAGE.maxStrength);
                Expansion.Outcome waiting = Expansion.turn(end, faction, flat(end));
                assertNull(waiting.kind());
                assertTrue(waiting.note().contains("dragon"), waiting.note());

                DragonWait.pretendKilled(true);
                Expansion.Outcome after = Expansion.turn(end, faction, flat(end));
                assertFalse(after.note().contains("dragon"), after.note());
            } finally {
                DragonWait.pretendKilled(null);
                for (Anchor anchor : owned(end, faction)) Conflicts.remove(end, anchor, Chronicle.COMMAND);
                FactionSettingsFiles.override(faction.id(), null);
                Territories.removeFaction(server, faction);
            }
        });
    }
}
