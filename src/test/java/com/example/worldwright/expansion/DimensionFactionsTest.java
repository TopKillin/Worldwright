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
import net.minecraft.resources.ResourceLocation;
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

/** Factions that live in other dimensions: their settings, seats, turns and territory. On made-up flat land. */
@ExtendWith(EphemeralTestServerProvider.class)
class DimensionFactionsTest {
    private static final BlockPos CENTER = new BlockPos(-96032, 64, 96032);

    /** Flat wastes at y 64, dry everywhere. */
    private record Flat(Holder<Biome> biome) implements Land {
        @Override public Holder<Biome> biome(int x, int z) { return biome; }
        @Override public int surface(int x, int z) { return 64; }
        @Override public boolean water(int x, int z) { return false; }
    }

    private static Land flat(ServerLevel level) {
        return new Flat(level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.NETHER_WASTES));
    }

    private static FactionSettings nether() {
        return FactionSettings.DEFAULT.withDimensions(List.of(Level.NETHER));
    }

    private static List<Anchor> owned(ServerLevel level, Faction faction) {
        return TerritoryData.get(level).anchors().stream().filter(anchor -> faction.id().equals(anchor.owner())).toList();
    }

    private interface Body {
        void run(ServerLevel overworld, ServerLevel nether, Faction faction) throws Exception;
    }

    /** A new faction living in the Nether, removed afterwards with every anchor it holds anywhere. */
    private static void withNetherFaction(MinecraftServer server, String id, Body body) {
        TestWorld.run(server, () -> {
            ServerLevel overworld = server.overworld(), nether = server.getLevel(Level.NETHER);
            assertNotNull(nether, "the test server has a Nether");
            Faction faction = Territories.createFaction(server, id, id, Chronicle.COMMAND);
            FactionSettingsFiles.override(faction.id(), nether());
            try {
                body.run(overworld, nether, faction);
            } finally {
                for (ServerLevel level : List.of(overworld, nether))
                    for (Anchor anchor : owned(level, faction)) Conflicts.remove(level, anchor, Chronicle.COMMAND);
                FactionSettingsFiles.override(faction.id(), null);
                ExpansionData.get(nether).setLastLoss(faction.id(), ExpansionData.NONE);
                Territories.removeFaction(server, faction);
            }
        });
    }

    @Test
    void settingsNameTheDimensionsAFactionLivesIn() {
        List<String> problems = new ArrayList<>();
        FactionSettings settings = FactionSettings.parse("""
                {"dimensions": ["minecraft:the_nether", "minecraft:the_end", "minecraft:the_nether", "Not A Dimension!"]}""", problems);
        assertEquals(1, problems.size(), problems.toString());
        assertEquals(List.of(Level.NETHER, Level.END), settings.dimensions());
        assertEquals(Level.NETHER, settings.seatDimension());
        assertTrue(settings.livesIn(Level.END));
        assertFalse(settings.livesIn(Level.OVERWORLD));

        // None named is the Overworld, as before.
        assertEquals(List.of(Level.OVERWORLD), FactionSettings.DEFAULT.home());
        assertTrue(FactionSettings.DEFAULT.livesIn(Level.OVERWORLD));
        assertFalse(FactionSettings.DEFAULT.livesIn(Level.NETHER));

        problems.clear();
        assertEquals(List.of(), FactionSettings.parse("{\"dimensions\": [\"Nope!\"]}", problems).dimensions());
        assertEquals(2, problems.size(), problems.toString());
        problems.clear();
        FactionSettings.parse("{\"dimensions\": \"minecraft:the_nether\"}", problems);
        assertEquals(1, problems.size(), problems.toString());
        assertEquals(ResourceLocation.withDefaultNamespace("the_nether"), Level.NETHER.location());
    }

    @Test
    void territoryIsOnWhereAFactionLives(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel nether = server.getLevel(Level.NETHER);
            assertNotNull(nether);
            assertTrue(Simulation.enabledIn(server.overworld()));
            assertFalse(Simulation.enabledIn(nether), "off by default");
            FactionSettingsFiles.override("dim_on", nether());
            try {
                assertTrue(Simulation.enabledIn(nether));
                assertTrue(FactionSettingsFiles.namedDimensions().contains("minecraft:the_nether"));
            } finally {
                FactionSettingsFiles.override("dim_on", null);
            }
            assertFalse(Simulation.enabledIn(nether), "off again once no faction lives there");
        });
    }

    @Test
    void aNetherFactionsSeatIsInTheNetherUnderTheSpawn(MinecraftServer server) {
        withNetherFaction(server, "dim_seat", (overworld, nether, faction) -> {
            List<Anchor> founded = Seats.seatAll(server, DimensionFactionsTest::flat, Integer.MAX_VALUE);
            assertEquals(1, founded.size(), founded.toString());
            Anchor seat = founded.getFirst();
            assertEquals(List.of(seat), owned(nether, faction));
            assertTrue(owned(overworld, faction).isEmpty(), "nothing in the Overworld");
            assertEquals(seat.id(), SeatData.get(server).seat(faction.id()));

            // Around the Overworld's spawn scaled down by 8, as a portal would lead.
            BlockPos center = Seats.center(nether);
            BlockPos spawn = overworld.getSharedSpawnPos();
            assertEquals(Math.floorDiv(spawn.getX(), 8), center.getX());
            assertEquals(Math.floorDiv(spawn.getZ(), 8), center.getZ());
            assertTrue(Sites.horizontal(center, seat.pos()) <= ExpansionRules.DEFAULTS.seatRange() + 32, seat.pos().toShortString());
        });
    }

    @Test
    void aFactionTakesTurnsOnlyWhereItLives(MinecraftServer server) {
        withNetherFaction(server, "dim_turn", (overworld, nether, faction) -> {
            // A camp a player placed in the Overworld: it stands, but the faction does nothing there by itself.
            Anchor away = Conflicts.found(overworld, CENTER, "away camp", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
            TerritoryData.get(overworld).setStrength(away, AnchorTier.CAMP.maxStrength);
            Expansion.Outcome there = Expansion.turn(overworld, faction, flat(overworld));
            assertNull(there.kind());
            assertTrue(there.note().contains("doesn't live in this dimension"), there.note());
            assertEquals(1, owned(overworld, faction).size());

            // At home in the Nether it founds as any faction does.
            TerritoryData data = TerritoryData.get(nether);
            Anchor camp = Conflicts.found(nether, CENTER, "home camp", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
            data.setStrength(camp, AnchorTier.CAMP.maxStrength);
            Simulation.runPass(nether);
            data.setFullSince(camp, nether.getGameTime());
            Expansion.Outcome home = Expansion.turn(nether, faction, flat(nether));
            assertEquals(Expansion.Kind.FOUND, home.kind(), home.note());
            assertEquals(2, owned(nether, faction).size());
        });
    }
}
