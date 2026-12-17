package com.example.worldwright.expansion;

import com.example.worldwright.ModBlocks;
import com.example.worldwright.TestWorld;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.director.Director;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.Territories;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The expansion turn: what a faction does with its power, on made-up flat land. */
@ExtendWith(EphemeralTestServerProvider.class)
class ExpansionTest {
    private static final BlockPos CENTER = new BlockPos(-120032, 64, 120032);
    private static final long DAY = 24000;

    /** Flat plains at y 64, dry everywhere. */
    private record Plains(Holder<Biome> biome) implements Land {
        @Override public Holder<Biome> biome(int x, int z) { return biome; }
        @Override public int surface(int x, int z) { return 64; }
        @Override public boolean water(int x, int z) { return false; }
    }

    private static Land plains(ServerLevel level) {
        return new Plains(level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS));
    }

    private interface Body {
        void run(ServerLevel level, Faction faction, Anchor camp, List<Anchor> made) throws Exception;
    }

    /**
     * A faction with one full camp at CENTER (not full long enough to go up a tier), after an influence pass.
     * Anchors the test adds to {@code made}, and any the faction founded, are removed afterwards.
     */
    private static void withCamp(MinecraftServer server, String id, Body body) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            TerritoryData data = TerritoryData.get(level);
            Faction faction = Territories.createFaction(server, id, id, Chronicle.COMMAND);
            Anchor camp = Conflicts.found(level, CENTER, id + " camp", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
            List<Anchor> made = new ArrayList<>();
            try {
                data.setStrength(camp, AnchorTier.CAMP.maxStrength);
                Simulation.runPass(level);
                data.setFullSince(camp, level.getGameTime());
                body.run(level, faction, camp, made);
            } finally {
                for (Anchor anchor : List.copyOf(data.anchors())) {
                    if (made.contains(anchor) || anchor == camp || id.equals(anchor.owner())) Conflicts.remove(level, anchor, Chronicle.COMMAND);
                }
                FactionSettingsFiles.override(faction.id(), null);
                ExpansionData.get(level).setLastLoss(faction.id(), ExpansionData.NONE);
                Territories.removeFaction(server, faction);
            }
        });
    }

    private static List<Anchor> owned(ServerLevel level, Faction faction) {
        return TerritoryData.get(level).anchors().stream().filter(anchor -> faction.id().equals(anchor.owner())).toList();
    }

    @Test
    void payingTakesFromEachAnchorInProportionAndLeavesWhatTheyKeep() {
        TerritoryData data = new TerritoryData();
        Anchor a = data.addAnchor(new BlockPos(0, 64, 0), "A", "f", AnchorTier.VILLAGE, 70, false);
        Anchor b = data.addAnchor(new BlockPos(500, 64, 0), "B", "f", AnchorTier.CAMP, 30, false);
        Anchor c = data.addAnchor(new BlockPos(1000, 64, 0), "C", "f", AnchorTier.CAMP, 5, false);
        // Above 10: 60, 20 and nothing. 40 of 80 is half of each.
        Expansion.pay(data, List.of(a, b, c), 40, 10);
        assertEquals(40, a.strength(), 0.01);
        assertEquals(20, b.strength(), 0.01);
        assertEquals(5, c.strength(), 0.01);
        // Never below what they keep, even when asked for more than there is.
        Expansion.pay(data, List.of(a, b, c), 500, 10);
        assertEquals(10, a.strength(), 0.01);
        assertEquals(10, b.strength(), 0.01);
    }

    @Test
    void aFactionWithPowerToSpareFoundsAPaperCampAtItsBestSite(MinecraftServer server) {
        withCamp(server, "exp_found", (level, faction, camp, made) -> {
            Sites.Site best = Sites.best(level, faction, plains(level));
            assertNotNull(best);
            Expansion.Outcome outcome = Expansion.turn(level, faction, plains(level));
            assertEquals(Expansion.Kind.FOUND, outcome.kind(), outcome.note());
            Anchor founded = outcome.anchor();
            assertEquals(best.pos(), founded.pos());
            assertEquals(AnchorTier.CAMP, founded.tier());
            assertEquals(faction.id(), founded.owner());
            assertTrue(founded.paper());
            assertFalse(founded.hasCore());
            assertEquals("Camp in the Plains", founded.name());
            // 40 with 10 kept is 30 to spare, all of it spent.
            assertEquals(10, camp.strength(), 0.01);
            assertEquals(2, owned(level, faction).size());

            // A paper camp projects influence like any other.
            Simulation.runPass(level);
            assertTrue(TerritoryData.get(level).cellAt(founded.pos()).influence(faction.index()) > 0);

            // Power has gone down: 10 + 30 is 40, which allows two anchors, and 30 of it isn't spare.
            Expansion.Outcome next = Expansion.turn(level, faction, plains(level));
            assertNull(next.kind(), next.note());
            assertEquals(2, owned(level, faction).size());
        });
    }

    @Test
    void anAnchorFullLongEnoughGoesUpATierBeforeAnythingIsFounded(MinecraftServer server) {
        withCamp(server, "exp_upgrade", (level, faction, camp, made) -> {
            TerritoryData data = TerritoryData.get(level);
            data.setFullSince(camp, level.getGameTime() - 2 * DAY);
            Expansion.Outcome outcome = Expansion.turn(level, faction, plains(level));
            assertEquals(Expansion.Kind.UPGRADE, outcome.kind(), outcome.note());
            assertEquals(AnchorTier.OUTPOST, camp.tier());
            assertEquals(20, camp.strength(), 0.01); // 30 above 10, 20 of it spent
            assertEquals(Anchor.NONE, camp.fullSince(), "no longer full at its new tier");
            assertFalse(camp.paper(), "no core, so nothing to swap");
            assertEquals(1, owned(level, faction).size());
        });
    }

    @Test
    void aFactionSavesUpForAnUpgradeItCantPayForYet(MinecraftServer server) {
        withCamp(server, "exp_save", (level, faction, camp, made) -> {
            TerritoryData data = TerritoryData.get(level);
            data.setTier(camp, AnchorTier.VILLAGE);
            data.setStrength(camp, AnchorTier.VILLAGE.maxStrength);
            data.setFullSince(camp, level.getGameTime() - 3 * DAY);
            // 70 to spare, 80 for a fortress.
            Expansion.Outcome outcome = Expansion.turn(level, faction, plains(level));
            assertNull(outcome.kind());
            assertTrue(outcome.note().contains("saving up"), outcome.note());
            assertEquals(AnchorTier.VILLAGE, camp.tier());
            assertEquals(1, owned(level, faction).size(), "doesn't found a camp with the power it is saving");
        });
    }

    @Test
    void onlyTheSeatBecomesACapitalAndOnlyOne(MinecraftServer server) {
        withCamp(server, "exp_capital", (level, faction, camp, made) -> {
            TerritoryData data = TerritoryData.get(level);
            // Two full fortresses. On a tie the first one is the seat: the camp.
            data.setTier(camp, AnchorTier.FORTRESS);
            data.setStrength(camp, 100);
            Anchor other = Conflicts.found(level, CENTER.east(400), "Other fortress", faction, AnchorTier.FORTRESS, false, Chronicle.COMMAND);
            made.add(other);
            data.setStrength(other, 100);
            data.setFullSince(camp, level.getGameTime() - 3 * DAY);
            data.setFullSince(other, level.getGameTime() - 5 * DAY);
            // Only anchors with a core can be the seat. These are far away and unloaded, so nothing is swapped.
            data.setHasCore(camp, true);
            data.setHasCore(other, true);
            assertSame(camp, Director.seat(data, faction.id()));
            assertSame(camp, Expansion.standing(level, faction).upgrade(), "the seat, though the other was full longer");

            // With a capital already, no fortress goes up.
            data.setTier(camp, AnchorTier.CAPITAL);
            data.setStrength(camp, 100);
            assertNull(Expansion.standing(level, faction).upgrade());
        });
    }

    @Test
    void aNearbyRuinIsReclaimedFirst(MinecraftServer server) {
        withCamp(server, "exp_reclaim", (level, faction, camp, made) -> {
            Anchor ruin = Conflicts.found(level, CENTER.south(150), "Old Ruin", faction, AnchorTier.OUTPOST, false, Chronicle.COMMAND);
            made.add(ruin);
            Conflicts.raze(level, ruin, null, Chronicle.COMMAND);
            Anchor far = Conflicts.found(level, CENTER.north(300), "Far Ruin", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
            made.add(far);
            Conflicts.raze(level, far, null, Chronicle.COMMAND);
            // Nearer, but right next to the camp: reclaiming it would add no land.
            Anchor beside = Conflicts.found(level, CENTER.east(40), "Ruin Beside", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
            made.add(beside);
            Conflicts.raze(level, beside, null, Chronicle.COMMAND);
            ExpansionData.get(level).setLastLoss(faction.id(), ExpansionData.NONE); // razing them counted as losses

            Expansion.Outcome outcome = Expansion.turn(level, faction, plains(level));
            assertEquals(Expansion.Kind.RECLAIM, outcome.kind(), outcome.note());
            assertSame(ruin, outcome.anchor());
            assertEquals(faction.id(), ruin.owner());
            assertEquals(AnchorTier.OUTPOST, ruin.tier(), "keeps its tier");
            assertTrue(ruin.paper(), "no core left, so it waits to be built");
            assertEquals(AnchorState.RUINED, beside.state(), "too close to a standing anchor");
            assertEquals(AnchorState.RUINED, far.state(), "beyond the reclaim distance");
            assertEquals(20, camp.strength(), 0.01); // 20 of 30 spent
        });
    }

    @Test
    void factionsLosingAWarOrAtTheirLimitOrToldNotToDoNothing(MinecraftServer server) {
        withCamp(server, "exp_none", (level, faction, camp, made) -> {
            TerritoryData data = TerritoryData.get(level);

            FactionSettingsFiles.override(faction.id(), new FactionSettings(List.of(), List.of(), Temper.STEADY, false));
            assertNull(Expansion.turn(level, faction, plains(level)).kind());
            FactionSettingsFiles.override(faction.id(), null);

            data.setState(camp, AnchorState.RAIDED, level.getGameTime() + DAY);
            assertTrue(Expansion.turn(level, faction, plains(level)).note().contains("war"));
            data.setState(camp, AnchorState.ACTIVE, Anchor.NONE);

            ExpansionData.get(level).setLastLoss(faction.id(), level.getGameTime() - DAY);
            assertTrue(Expansion.turn(level, faction, plains(level)).note().contains("war"));
            ExpansionData.get(level).setLastLoss(faction.id(), level.getGameTime() - 4 * DAY);

            // 40 power allows two anchors; with a second one it has as many as it may.
            Anchor second = Conflicts.found(level, CENTER.west(400), "second", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
            made.add(second);
            data.setStrength(second, 0);
            Expansion.Outcome full = Expansion.turn(level, faction, plains(level));
            assertNull(full.kind());
            assertTrue(full.note().contains("as many anchors"), full.note());
            assertEquals(2, owned(level, faction).size());
        });
    }

    @Test
    void anUpgradedCoreIsSwappedAtOnceWhenLoadedAndLaterWhenNot(MinecraftServer server) {
        withCamp(server, "exp_core", (level, faction, camp, made) -> {
            TerritoryData data = TerritoryData.get(level);
            // Loaded: the spawn chunks.
            BlockPos here = level.getSharedSpawnPos().offset(3, 40, 3);
            level.setBlock(here, ModBlocks.CORES.get(AnchorTier.CAMP).get().defaultBlockState(), Block.UPDATE_ALL);
            Anchor loaded = data.addAnchor(here, "Loaded core", faction.id(), AnchorTier.CAMP, 40, true);
            made.add(loaded);
            try {
                Conflicts.upgrade(level, loaded, Chronicle.COMMAND);
                assertEquals(AnchorTier.OUTPOST, loaded.tier());
                assertFalse(loaded.paper());
                assertSame(ModBlocks.CORES.get(AnchorTier.OUTPOST).get(), level.getBlockState(here).getBlock());
            } finally {
                Conflicts.remove(level, loaded, Chronicle.COMMAND);
                level.setBlock(here, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }

            // Not loaded: paper until its chunk loads.
            Anchor away = data.addAnchor(CENTER.east(5000), "Far core", faction.id(), AnchorTier.CAMP, 40, true);
            made.add(away);
            assertFalse(level.isLoaded(away.pos()));
            Conflicts.upgrade(level, away, Chronicle.COMMAND);
            assertEquals(AnchorTier.OUTPOST, away.tier());
            assertTrue(away.paper());
        });
    }
}
