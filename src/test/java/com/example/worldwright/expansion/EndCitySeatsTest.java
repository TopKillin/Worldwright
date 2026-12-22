package com.example.worldwright.expansion;

import com.example.worldwright.TestWorld;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorCoreBlock;
import com.example.worldwright.anchor.AnchorCores;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.structure.Structures;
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
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** End factions' seats beside End cities. */
@ExtendWith(EphemeralTestServerProvider.class)
class EndCitySeatsTest {
    /** A made-up city on an island of level ground at y 60; void everywhere else. */
    private static final BoundingBox CITY = new BoundingBox(1500, 60, -10, 1520, 140, 10);
    private static final int ISLAND = 64;

    private record Island(Holder<Biome> biome, @Nullable BoundingBox city) implements Land {
        @Override public Holder<Biome> biome(int x, int z) { return biome; }
        @Override public int surface(int x, int z) {
            return Math.abs(x - 1510) < ISLAND && Math.abs(z) < ISLAND ? 60 : 0;
        }
        /** Over the void there is nothing to stand on, which counts as water, as on real land. */
        @Override public boolean water(int x, int z) { return surface(x, z) == 0; }
        @Override public BoundingBox seatStructure(int x, int z, int chunks) { return city; }
    }

    private static Land island(ServerLevel level) {
        return new Island(level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.END_HIGHLANDS), CITY);
    }

    private static List<Anchor> owned(ServerLevel level, Faction faction) {
        return TerritoryData.get(level).anchors().stream().filter(anchor -> faction.id().equals(anchor.owner())).toList();
    }

    private static Faction endFaction(MinecraftServer server, String id) {
        Faction faction = Territories.createFaction(server, id, id, Chronicle.COMMAND);
        FactionSettingsFiles.override(faction.id(), FactionSettings.DEFAULT.withDimensions(List.of(Level.END)));
        return faction;
    }

    private static void remove(MinecraftServer server, ServerLevel end, Faction faction) {
        for (Anchor anchor : owned(end, faction)) Conflicts.remove(end, anchor, Chronicle.COMMAND);
        FactionSettingsFiles.override(faction.id(), null);
        Territories.removeFaction(server, faction);
    }

    @Test
    void theTagNamesEndCities(MinecraftServer server) {
        TestWorld.run(server, () -> {
            var tag = server.registryAccess().registryOrThrow(Registries.STRUCTURE).getTag(GeneratedLand.SEAT_STRUCTURES);
            assertTrue(tag.isPresent(), "the tag is loaded");
            assertTrue(tag.get().stream().anyMatch(structure -> structure.is(ResourceLocation.withDefaultNamespace("end_city"))));
        });
    }

    @Test
    void anEndFactionsSeatStandsBesideACityWithOnlyItsCore(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel end = server.getLevel(Level.END);
            assertNotNull(end);
            Faction first = endFaction(server, "city_first"), second = endFaction(server, "city_second");
            try {
                List<Anchor> founded = Seats.seatAll(server, EndCitySeatsTest::island, Integer.MAX_VALUE);
                // One of them gets the city; there is only one.
                List<Anchor> seats = new ArrayList<>(owned(end, first));
                seats.addAll(owned(end, second));
                assertEquals(1, seats.size(), seats.toString());
                Anchor seat = seats.getFirst();
                assertTrue(founded.contains(seat));
                assertTrue(seat.bare(), "beside a city it is bare");
                assertTrue(seat.paper() && seat.hasCore());
                assertEquals(AnchorTier.VILLAGE, seat.tier());
                assertFalse(Structures.ours(seat), "Worldwright builds nothing there");
                BlockPos pos = seat.pos();
                assertEquals(60, pos.getY());
                assertFalse(CITY.isInside(new BlockPos(pos.getX(), CITY.minY() + 1, pos.getZ())), "outside the city");
                assertTrue(CITY.inflatedBy(10).isInside(new BlockPos(pos.getX(), CITY.minY() + 1, pos.getZ())), "right beside it");

                // The other gets none for now: the city is taken, and the rest of the made-up End is void.

                // When its chunk loads, the core goes in.
                end.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
                assertTrue(AnchorCores.buildCore(end, seat));
                assertInstanceOf(AnchorCoreBlock.class, end.getBlockState(pos).getBlock());
                assertFalse(TerritoryData.get(end).anchor(seat.id()).paper());
            } finally {
                remove(server, end, first);
                remove(server, end, second);
            }
        });
    }

    @Test
    void aCityOverTheVoidHasNoSpotBesideIt() {
        Land voidLand = new Land() {
            @Override public Holder<Biome> biome(int x, int z) { throw new UnsupportedOperationException(); }
            @Override public int surface(int x, int z) { return 0; }
            @Override public boolean water(int x, int z) { return false; }
        };
        assertNull(Seats.beside(voidLand, CITY, 0));
    }

    @Test
    void theRealEndHasCitiesToFind(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel end = server.getLevel(Level.END);
            assertNotNull(end);
            GeneratedLand land = new GeneratedLand(end);
            long start = System.nanoTime();
            List<BlockPos> spots = Seats.besideStructures(end, land);
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertFalse(spots.isEmpty(), "found End cities with room beside them");
            assertTrue(millis < 10_000, "searched in " + millis + " ms");
            for (BlockPos spot : spots) {
                assertFalse(Sites.keptClear(end, spot), spot.toShortString());
                assertTrue(spot.getY() > end.getMinBuildHeight() + 1, "on ground: " + spot.toShortString());
            }
            // No seat structures in the Overworld unless a data pack adds some.
            assertNull(new GeneratedLand(server.overworld()).seatStructure(0, 0, 4));
        });
    }
}
