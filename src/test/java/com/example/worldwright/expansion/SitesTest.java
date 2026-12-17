package com.example.worldwright.expansion;

import com.example.worldwright.TestWorld;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Cell;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.Territories;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.*;

/** Where a faction would put a new camp, on made-up land, so each rule can be checked on its own. */
@ExtendWith(EphemeralTestServerProvider.class)
class SitesTest {
    private static final BlockPos CENTER = new BlockPos(80032, 64, 80032);

    /** Flat land at y 64 unless told otherwise. */
    private record FakeLand(BiFunction<Integer, Integer, Holder<Biome>> biomes, BiPredicate<Integer, Integer> wet,
                            BiFunction<Integer, Integer, Integer> heights) implements Land {
        @Override public Holder<Biome> biome(int x, int z) { return biomes.apply(x, z); }
        @Override public int surface(int x, int z) { return heights.apply(x, z); }
        @Override public boolean water(int x, int z) { return wet.test(x, z); }
    }

    private static Holder<Biome> biome(ServerLevel level, ResourceKey<Biome> key) {
        return level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(key);
    }

    private static FakeLand plains(ServerLevel level) {
        Holder<Biome> plains = biome(level, Biomes.PLAINS);
        return new FakeLand((x, z) -> plains, (x, z) -> false, (x, z) -> 64);
    }

    private interface Body {
        void run(ServerLevel level, Faction faction, Anchor camp) throws Exception;
    }

    /** A faction with one camp at CENTER, after an influence pass, cleaned up afterwards. */
    private static void withCamp(MinecraftServer server, String id, Body body) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            Faction faction = Territories.createFaction(server, id, id, Chronicle.COMMAND);
            Anchor camp = Conflicts.found(level, CENTER, id + " camp", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
            try {
                Simulation.runPass(level);
                body.run(level, faction, camp);
            } finally {
                Conflicts.remove(level, camp, Chronicle.COMMAND);
                FactionSettingsFiles.override(faction.id(), null);
                Territories.removeFaction(server, faction);
            }
        });
    }

    @Test
    void sitesAreUnownedLandNextToTheFactionsOwnAwayFromOtherAnchors(MinecraftServer server) {
        withCamp(server, "site_basic", (level, faction, camp) -> {
            List<Sites.Site> sites = Sites.rank(level, faction, plains(level));
            assertFalse(sites.isEmpty());
            TerritoryData data = TerritoryData.get(level);
            for (Sites.Site site : sites) {
                Cell cell = data.cell(site.cell());
                assertTrue(cell == null || cell.controller() == Cell.NOBODY, "unowned: " + site);
                assertTrue(Sites.horizontal(site.pos(), CENTER) >= ExpansionRules.DEFAULTS.anchorMinDistance(), "away from the camp: " + site);
                assertTrue(Sites.horizontal(site.pos(), CENTER) <= 3 * 64, "next to its land, not across the map: " + site);
                assertEquals(64, site.pos().getY());
            }
            for (int i = 1; i < sites.size(); i++) assertTrue(sites.get(i - 1).score() >= sites.get(i).score(), "best first");
        });
    }

    @Test
    void aLikedBiomeWinsAndAnAvoidedOneComesLast(MinecraftServer server) {
        withCamp(server, "site_biomes", (level, faction, camp) -> {
            Holder<Biome> plains = biome(level, Biomes.PLAINS), desert = biome(level, Biomes.DESERT);
            FakeLand eastIsDesert = new FakeLand((x, z) -> x > CENTER.getX() ? desert : plains, (x, z) -> false, (x, z) -> 64);

            FactionSettingsFiles.override(faction.id(), new FactionSettings(List.of("minecraft:desert"), List.of(), Temper.STEADY));
            assertTrue(Sites.best(level, faction, eastIsDesert).pos().getX() > CENTER.getX(), "it likes the desert to the east");

            FactionSettingsFiles.override(faction.id(), new FactionSettings(List.of(), List.of("minecraft:desert"), Temper.STEADY));
            List<Sites.Site> sites = Sites.rank(level, faction, eastIsDesert);
            assertTrue(sites.getFirst().pos().getX() <= CENTER.getX(), "it avoids the desert");
            assertTrue(sites.getLast().avoided(), "but still has it, last");
            boolean seenAvoided = false;
            for (Sites.Site site : sites) {
                if (site.avoided()) seenAvoided = true;
                else assertFalse(seenAvoided, "avoided places come after all the others");
            }
        });
    }

    @Test
    void waterAndSteepGroundAreLeftOut(MinecraftServer server) {
        withCamp(server, "site_ground", (level, faction, camp) -> {
            Holder<Biome> plains = biome(level, Biomes.PLAINS);
            FakeLand eastIsSea = new FakeLand((x, z) -> plains, (x, z) -> x > CENTER.getX() + 40, (x, z) -> 64);
            for (Sites.Site site : Sites.rank(level, faction, eastIsSea)) assertTrue(site.pos().getX() <= CENTER.getX() + 40, "not in the sea: " + site);

            FakeLand westIsCliffs = new FakeLand((x, z) -> plains, (x, z) -> false, (x, z) -> x < CENTER.getX() - 40 ? 64 + (x & 31) : 64);
            for (Sites.Site site : Sites.rank(level, faction, westIsCliffs)) assertTrue(site.pos().getX() >= CENTER.getX() - 56, "not on cliffs: " + site);
        });
    }

    @Test
    void temperDecidesWhetherItSettlesTowardItsEnemies(MinecraftServer server) {
        withCamp(server, "site_temper", (level, faction, camp) -> {
            Faction enemy = Territories.createFaction(server, "site_enemy", "Enemy", Chronicle.COMMAND);
            FactionRegistry.get(server).setEnemies(faction, enemy, true);
            Anchor theirs = null;
            try {
                theirs = Conflicts.found(level, CENTER.south(700), "Enemy camp", enemy, AnchorTier.CAMP, false, Chronicle.COMMAND);
                FactionSettingsFiles.override(faction.id(), new FactionSettings(List.of(), List.of(), Temper.AGGRESSIVE));
                assertTrue(Sites.best(level, faction, plains(level)).pos().getZ() > CENTER.getZ(), "toward the enemy in the south");
                FactionSettingsFiles.override(faction.id(), new FactionSettings(List.of(), List.of(), Temper.CAUTIOUS));
                assertTrue(Sites.best(level, faction, plains(level)).pos().getZ() < CENTER.getZ(), "away from it");
            } finally {
                if (theirs != null) Conflicts.remove(level, theirs, Chronicle.COMMAND);
                Territories.removeFaction(server, enemy);
            }
        });
    }

    @Test
    void factionsKeepAwayFromPlayersHomes(MinecraftServer server) {
        withCamp(server, "site_homes", (level, faction, camp) -> {
            UUID player = UUID.randomUUID();
            BlockPos home = CENTER.east(128);
            Homes homes = Homes.get(server);
            homes.set(player, GlobalPos.of(Level.OVERWORLD, home));
            try {
                List<Sites.Site> sites = Sites.rank(level, faction, plains(level));
                assertFalse(sites.isEmpty());
                for (Sites.Site site : sites) assertTrue(Sites.horizontal(site.pos(), home) >= 128, "away from the home: " + site);
            } finally {
                homes.set(player, null);
            }
        });
    }

    @Test
    void aFactionWithNoAnchorHasNowhereToGrowFrom(MinecraftServer server) {
        TestWorld.run(server, () -> {
            Faction faction = Territories.createFaction(server, "site_none", "None", Chronicle.COMMAND);
            try {
                assertEquals(List.of(), Sites.rank(server.overworld(), faction, plains(server.overworld())));
            } finally {
                Territories.removeFaction(server, faction);
            }
        });
    }

    @Test
    void realLandIsReadWithoutGeneratingIt(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            int x = 91234, z = -87654;
            assertFalse(level.hasChunk(x >> 4, z >> 4));
            GeneratedLand land = new GeneratedLand(level);
            assertNotNull(land.biome(x, z));
            int y = land.surface(x, z);
            assertTrue(y >= level.getMinBuildHeight() && y <= level.getMaxBuildHeight(), "y " + y);
            land.water(x, z);
            assertFalse(level.hasChunk(x >> 4, z >> 4), "nothing was generated");
        });
    }

    @Test
    void aShortListIsTheTopOfTheFullOneAndReadsLessGround(MinecraftServer server) {
        withCamp(server, "site_limit", (level, faction, camp) -> {
            Holder<Biome> plains = biome(level, Biomes.PLAINS), desert = biome(level, Biomes.DESERT);
            FactionSettingsFiles.override(faction.id(), new FactionSettings(List.of("minecraft:desert"), List.of(), Temper.STEADY));
            int[] reads = {0};
            // A liked desert to the east, plains elsewhere, all flat.
            FakeLand land = new FakeLand((x, z) -> x > CENTER.getX() + 64 ? desert : plains, (x, z) -> false, (x, z) -> {
                reads[0]++;
                return 64;
            });
            List<Sites.Site> all = Sites.rank(level, faction, land);
            int readsAll = reads[0];
            reads[0] = 0;
            List<Sites.Site> top = Sites.rank(level, faction, land, 3);
            assertEquals(3, top.size());
            for (int i = 0; i < 3; i++) assertEquals(all.get(i).score(), top.get(i).score(), 1e-9, "same scores in the same order");
            assertTrue(reads[0] < readsAll, reads[0] + " reads for 3, " + readsAll + " for all");
        });
    }
}
