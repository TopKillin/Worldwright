package com.example.worldwright.expansion;

import com.example.worldwright.TestWorld;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.territory.Territories;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Seats: one village for each new faction, placed around the world spawn on made-up land. */
@ExtendWith(EphemeralTestServerProvider.class)
class SeatsTest {
    /** Flat and dry; desert east of the spawn, plains west of it. */
    private record HalfDesert(Holder<Biome> desert, Holder<Biome> plains, int spawnX) implements Land {
        @Override public Holder<Biome> biome(int x, int z) { return x > spawnX ? desert : plains; }
        @Override public int surface(int x, int z) { return 70; }
        @Override public boolean water(int x, int z) { return false; }
    }

    private static Holder<Biome> biome(ServerLevel level, ResourceKey<Biome> key) {
        return level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(key);
    }

    private static Land land(ServerLevel level) {
        return new HalfDesert(biome(level, Biomes.DESERT), biome(level, Biomes.PLAINS), level.getSharedSpawnPos().getX());
    }

    private interface Body {
        void run(ServerLevel level, List<Faction> factions) throws Exception;
    }

    /** New factions with these ids, removed afterwards with every anchor they hold. */
    private static void withFactions(MinecraftServer server, List<String> ids, Body body) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            List<Faction> factions = new ArrayList<>();
            for (String id : ids) factions.add(Territories.createFaction(server, id, id, Chronicle.COMMAND));
            try {
                body.run(level, factions);
            } finally {
                TerritoryData data = TerritoryData.get(level);
                for (Faction faction : factions) {
                    for (Anchor anchor : List.copyOf(data.anchors())) {
                        if (faction.id().equals(anchor.owner())) Conflicts.remove(level, anchor, Chronicle.COMMAND);
                    }
                    FactionSettingsFiles.override(faction.id(), null);
                    Territories.removeFaction(server, faction);
                }
            }
        });
    }

    @Test
    void seatsAreAroundTheSpawnBeyondItsDistanceBestFirst(MinecraftServer server) {
        withFactions(server, List.of("seat_rank"), (level, factions) -> {
            List<Seats.Site> sites = Seats.rank(level, factions.getFirst(), land(level));
            assertFalse(sites.isEmpty());
            BlockPos spawn = level.getSharedSpawnPos();
            ExpansionRules rules = ExpansionRules.DEFAULTS;
            for (Seats.Site site : sites) {
                double distance = Sites.horizontal(spawn, site.pos());
                assertTrue(distance >= rules.spawnDistance(), "away from the spawn: " + site);
                assertTrue(distance <= rules.seatRange() + 32, "within the seat range: " + site);
                assertEquals(70, site.pos().getY());
            }
            for (int i = 1; i < sites.size(); i++) assertTrue(sites.get(i - 1).score() >= sites.get(i).score(), "best first");
            // With nothing liked, nearer the spawn is better.
            assertTrue(Sites.horizontal(spawn, sites.getFirst().pos()) < rules.spawnDistance() + 64);
        });
    }

    @Test
    void biomeTasteCountsMost(MinecraftServer server) {
        withFactions(server, List.of("seat_taste"), (level, factions) -> {
            Faction faction = factions.getFirst();
            int spawnX = level.getSharedSpawnPos().getX();
            FactionSettingsFiles.override(faction.id(), new FactionSettings(List.of("minecraft:desert"), List.of(), Temper.STEADY));
            List<Seats.Site> liked = Seats.rank(level, faction, land(level));
            assertTrue(liked.getFirst().pos().getX() > spawnX, "a liked desert beats nearer plains: " + liked.getFirst());
            assertEquals("minecraft:desert", liked.getFirst().biome());

            FactionSettingsFiles.override(faction.id(), new FactionSettings(List.of(), List.of("minecraft:desert"), Temper.STEADY));
            List<Seats.Site> avoided = Seats.rank(level, faction, land(level));
            boolean seenAvoided = false;
            for (Seats.Site site : avoided) {
                if (site.avoided()) seenAvoided = true;
                else assertFalse(seenAvoided, "avoided places come last");
            }
            assertTrue(seenAvoided);
            assertTrue(avoided.getFirst().pos().getX() <= spawnX);
        });
    }

    @Test
    void aSeatIsAPaperVillageAndSeatsKeepTheirDistance(MinecraftServer server) {
        withFactions(server, List.of("seat_one", "seat_two"), (level, factions) -> {
            Anchor first = Seats.found(level, factions.get(0), land(level));
            Anchor second = Seats.found(level, factions.get(1), land(level));
            assertNotNull(first);
            assertNotNull(second);
            assertEquals(AnchorTier.VILLAGE, first.tier());
            assertTrue(first.paper());
            assertFalse(first.hasCore());
            assertEquals(ExpansionRules.DEFAULTS.seatStrength(), first.strength(), 0.01);
            assertEquals("Seat of seat_one", first.name());
            assertEquals(factions.get(0).id(), first.owner());
            SeatData seats = SeatData.get(server);
            assertEquals(first.id(), seats.seat(factions.get(0).id()));
            assertTrue(Sites.horizontal(first.pos(), second.pos()) >= ExpansionRules.DEFAULTS.seatDistance(),
                    first.pos() + " and " + second.pos());
        });
    }

    @Test
    void onlyNewFactionsWithoutLandAndWithoutOptingOutGetASeat(MinecraftServer server) {
        withFactions(server, List.of("seat_new", "seat_landed", "seat_no"), (level, factions) -> {
            Faction fresh = factions.get(0), landed = factions.get(1), optedOut = factions.get(2);
            Conflicts.found(level, level.getSharedSpawnPos().offset(-3000, 0, 3000), "own camp", landed, AnchorTier.CAMP, false, Chronicle.COMMAND);
            FactionSettingsFiles.override(optedOut.id(), new FactionSettings(List.of(), List.of(), Temper.STEADY, true, false));

            List<Anchor> founded = Seats.seatAll(server, SeatsTest::land, Integer.MAX_VALUE);
            assertEquals(1, founded.size(), founded.toString());
            assertEquals(fresh.id(), founded.getFirst().owner());
            SeatData seats = SeatData.get(server);
            assertTrue(seats.done(landed.id()));
            assertNull(seats.seat(landed.id()));
            assertTrue(seats.done(optedOut.id()));
            assertEquals(1, TerritoryData.get(level).countOwnedBy(landed.id()), "no seat for a faction that holds land");
            assertEquals(0, TerritoryData.get(level).countOwnedBy(optedOut.id()));

            // Once seated, a faction that loses its seat doesn't get another.
            Conflicts.raze(level, founded.getFirst(), null, Chronicle.COMMAND);
            assertTrue(Seats.seatAll(server, SeatsTest::land, Integer.MAX_VALUE).isEmpty());
        });
    }

    @Test
    void aRemovedFactionIsForgotten(MinecraftServer server) {
        TestWorld.run(server, () -> {
            Faction faction = Territories.createFaction(server, "seat_gone", "seat_gone", Chronicle.COMMAND);
            SeatData.get(server).setDone(faction.id(), "");
            Territories.removeFaction(server, faction);
            assertFalse(SeatData.get(server).done("seat_gone"));
        });
    }

    /** Counts how often the ground is read. */
    private static final class Counting implements Land {
        final Land inner;
        int reads;
        Counting(Land inner) { this.inner = inner; }
        @Override public Holder<Biome> biome(int x, int z) { return inner.biome(x, z); }
        @Override public int surface(int x, int z) { reads++; return inner.surface(x, z); }
        @Override public boolean water(int x, int z) { return inner.water(x, z); }
    }

    @Test
    void aShortListIsTheTopOfTheFullOneAndReadsLessGround(MinecraftServer server) {
        withFactions(server, List.of("seat_limit"), (level, factions) -> {
            Faction faction = factions.getFirst();
            FactionSettingsFiles.override(faction.id(), new FactionSettings(List.of("minecraft:desert"), List.of(), Temper.STEADY));
            Counting all = new Counting(land(level));
            List<Seats.Site> full = Seats.rank(level, faction, all);
            Counting few = new Counting(land(level));
            List<Seats.Site> top = Seats.rank(level, faction, few, 3);
            assertEquals(3, top.size());
            for (int i = 0; i < 3; i++) assertEquals(full.get(i).pos(), top.get(i).pos());
            assertTrue(few.reads * 4 < all.reads, few.reads + " reads for 3, " + all.reads + " for all");
        });
    }
}
