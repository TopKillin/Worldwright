package com.example.worldwright.structure;

import com.example.worldwright.ModBlocks;
import com.example.worldwright.TestWorld;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.expansion.FactionSettings;
import com.example.worldwright.expansion.FactionSettingsFiles;
import com.example.worldwright.expansion.Temper;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.territory.Territories;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(EphemeralTestServerProvider.class)
class StructuresTest {
    /** Flat land is made this high, above anything the world generated. */
    private static final int GROUND = 200;

    private interface Work {
        void run(ServerLevel level, Faction faction, BlockPos center) throws Exception;
    }

    /** A faction, and flat grass around {@code center} far enough out for a capital moved as far as it may go. */
    private static void withLand(MinecraftServer server, String id, int x, int z, Work work) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            BlockPos center = new BlockPos(x, GROUND + 1, z);
            int reach = Layouts.radius(AnchorTier.CAPITAL) + Structures.MAX_SHIFT + Structures.MARGIN + 8;
            for (int cx = (x - reach) >> 4; cx <= (x + reach) >> 4; cx++) {
                for (int cz = (z - reach) >> 4; cz <= (z + reach) >> 4; cz++) level.getChunk(cx, cz);
            }
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    level.setBlock(pos.set(x + dx, GROUND - 1, z + dz), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(pos.set(x + dx, GROUND, z + dz), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                    for (int y = GROUND + 1; y < GROUND + 30; y++) level.setBlock(pos.set(x + dx, y, z + dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
            Faction faction = Territories.createFaction(server, id, id, Chronicle.COMMAND);
            try {
                work.run(level, faction, center);
            } finally {
                FactionSettingsFiles.override(faction.id(), null);
                Territories.removeFaction(server, faction, Chronicle.COMMAND);
            }
        });
    }

    private static Anchor paper(ServerLevel level, Faction faction, BlockPos pos, AnchorTier tier) throws Conflicts.ConflictException {
        Anchor anchor = Conflicts.found(level, pos, "Test " + tier.id(), faction, tier, false, Chronicle.COMMAND);
        TerritoryData.get(level).setPaper(anchor, true);
        return anchor;
    }

    private static Block at(ServerLevel level, BlockPos center, int x, int y, int z) {
        return level.getBlockState(center.offset(x, y, z)).getBlock();
    }

    @Test
    void aCampIsBuiltAroundItsCoreInTheFactionsColor(MinecraftServer server) {
        withLand(server, "build_camp", 41000, 41000, (level, faction, center) -> {
            Anchor anchor = paper(level, faction, center, AnchorTier.CAMP);
            assertTrue(Structures.waiting(anchor));
            assertEquals(Structures.Result.BUILT, Structures.build(level, anchor));
            assertEquals(center, anchor.pos(), "flat and empty: it stays where it was meant to be");
            assertEquals(ModBlocks.CORES.get(AnchorTier.CAMP).get(), at(level, center, 0, 0, 0));
            assertEquals(Blocks.CAMPFIRE, at(level, center, 0, 0, 2));
            Layouts.Style style = Layouts.Style.of(faction.color());
            assertEquals(style.cloth().getBlock(), at(level, center, 5, 0, 0), "tents in the faction's color");
            assertEquals(Blocks.DIRT_PATH, at(level, center, 0, -1, 5));
            assertFalse(anchor.paper());
            assertTrue(anchor.hasCore());
            assertEquals(AnchorTier.CAMP, anchor.builtTier());
            assertFalse(Structures.waiting(anchor));
        });
    }

    @Test
    void anUpgradeBuildsOutwardAndSparesWhatAPlayerBuilt(MinecraftServer server) {
        withLand(server, "build_upgrade", 43000, 41000, (level, faction, center) -> {
            Anchor anchor = paper(level, faction, center, AnchorTier.CAMP);
            assertEquals(Structures.Result.BUILT, Structures.build(level, anchor));
            // A player's block where the outpost's wall goes.
            level.setBlockAndUpdate(center.offset(8, 0, 1), Blocks.COBBLESTONE.defaultBlockState());
            Conflicts.upgrade(level, anchor, Chronicle.COMMAND);
            assertTrue(anchor.paper(), "waits for its chunks, like a new anchor");
            assertEquals(ModBlocks.CORES.get(AnchorTier.CAMP).get(), at(level, center, 0, 0, 0), "nothing changes until it's built");
            assertEquals(Structures.Result.BUILT, Structures.build(level, anchor));
            assertEquals(ModBlocks.CORES.get(AnchorTier.OUTPOST).get(), at(level, center, 0, 0, 0));
            assertEquals(Blocks.OAK_LOG, at(level, center, 8, 0, 0), "the ring wall");
            assertEquals(Blocks.COBBLESTONE, at(level, center, 8, 0, 1), "the player's block stays");
            assertEquals(Blocks.CAMPFIRE, at(level, center, 0, 0, 2), "the camp still stands inside");
            assertEquals(Blocks.AIR, at(level, center, 0, 0, 8), "the gate is open");
            assertEquals(Blocks.LADDER, at(level, center, -6, 2, -6), "the lookout's ladder held on");
            assertEquals(AnchorTier.OUTPOST, anchor.builtTier());
        });
    }

    @Test
    void aFirstStructureMovesAwayFromAPlayersBuild(MinecraftServer server) {
        withLand(server, "build_moves", 45000, 41000, (level, faction, center) -> {
            level.setBlockAndUpdate(center.offset(2, 0, 0), Blocks.OAK_PLANKS.defaultBlockState());
            Anchor anchor = paper(level, faction, center, AnchorTier.CAMP);
            assertEquals(Structures.Result.BUILT, Structures.build(level, anchor));
            assertNotEquals(center, anchor.pos(), "moved to where there's room");
            assertTrue(anchor.pos().distManhattan(center) <= 2 * Structures.MAX_SHIFT);
            assertEquals(Blocks.OAK_PLANKS, at(level, center, 2, 0, 0));
            assertSame(anchor, TerritoryData.get(level).anchorAt(anchor.pos()), "found at its new place");
            assertNull(TerritoryData.get(level).anchorAt(center));
            int reach = Layouts.radius(AnchorTier.CAMP);
            assertTrue(Math.abs(anchor.pos().getX() - center.getX() - 2) > reach || Math.abs(anchor.pos().getZ() - center.getZ()) > reach,
                    "the planks are outside the camp");
        });
    }

    @Test
    void withNoRoomAnywhereNearItStaysPaper(MinecraftServer server) {
        withLand(server, "build_no_room", 47000, 41000, (level, faction, center) -> {
            int reach = Layouts.radius(AnchorTier.CAMP) + Structures.MAX_SHIFT;
            for (int x = -reach; x <= reach; x += 4) {
                for (int z = -reach; z <= reach; z += 4) level.setBlockAndUpdate(center.offset(x, 0, z), Blocks.OAK_PLANKS.defaultBlockState());
            }
            level.setBlockAndUpdate(center, Blocks.AIR.defaultBlockState());
            Anchor anchor = paper(level, faction, center, AnchorTier.CAMP);
            assertEquals(Structures.Result.NO_ROOM, Structures.build(level, anchor));
            assertTrue(anchor.paper());
            assertEquals(center, anchor.pos());
            assertEquals(Blocks.AIR, at(level, center, 0, 0, 0));
        });
    }

    @Test
    void aCapitalsKeepStandsWhereTheCampWas(MinecraftServer server) {
        withLand(server, "build_capital", 49000, 41000, (level, faction, center) -> {
            Anchor anchor = paper(level, faction, center, AnchorTier.CAMP);
            assertEquals(Structures.Result.BUILT, Structures.build(level, anchor));
            TerritoryData.get(level).setTier(anchor, AnchorTier.CAPITAL);
            TerritoryData.get(level).setPaper(anchor, true);
            assertEquals(Structures.Result.BUILT, Structures.build(level, anchor));
            assertEquals(ModBlocks.CORES.get(AnchorTier.CAPITAL).get(), at(level, center, 0, 0, 0));
            assertEquals(Blocks.STONE_BRICKS, at(level, center, 4, 0, 0), "the keep's wall");
            assertEquals(Blocks.AIR, at(level, center, 0, 0, 2), "the campfire is gone");
            assertEquals(Blocks.AIR, at(level, center, 5, 0, 0), "and the tents outside the keep too");
            assertEquals(Blocks.STONE_BRICKS, at(level, center, 22, 0, 5), "the outer wall");
            assertEquals(Blocks.OAK_LOG, at(level, center, 13, 0, 5), "the village's wall still stands inside");
        });
    }

    @Test
    void aFactionCanBuildItsOwnTemplate(MinecraftServer server) {
        withLand(server, "build_template", 51000, 41000, (level, faction, center) -> {
            // A 3 × 2 × 3 hut: a core in one corner of the floor, a gold block in the other.
            BlockPos workshop = center.offset(40, 0, 40);
            for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) {
                level.setBlockAndUpdate(workshop.offset(x, 0, z), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(workshop.offset(x, 1, z), Blocks.BRICKS.defaultBlockState());
            }
            level.setBlockAndUpdate(workshop, ModBlocks.CORES.get(AnchorTier.CAMP).get().defaultBlockState());
            level.setBlockAndUpdate(workshop.offset(2, 0, 2), Blocks.GOLD_BLOCK.defaultBlockState());
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("worldwright_test", "hut");
            StructureTemplate template = level.getStructureManager().getOrCreate(id);
            template.fillFromWorld(level, workshop, new Vec3i(3, 2, 3), false, null);
            FactionSettingsFiles.override(faction.id(), new FactionSettings(List.of(), List.of(), Temper.STEADY, true, true,
                    Map.of(AnchorTier.CAMP, id)));

            Anchor anchor = paper(level, faction, center, AnchorTier.CAMP);
            assertEquals(Structures.Result.BUILT, Structures.build(level, anchor));
            assertEquals(ModBlocks.CORES.get(AnchorTier.CAMP).get(), at(level, center, 0, 0, 0), "the template's core is the anchor");
            assertEquals(Blocks.GOLD_BLOCK, at(level, center, 2, 0, 2));
            assertEquals(Blocks.BRICKS, at(level, center, 1, 1, 1));
            assertNotEquals(Blocks.CAMPFIRE, at(level, center, 0, 0, 2), "not Worldwright's camp");
        });
    }

    @Test
    void treesAreNaturalButPlacedLogsAndLeavesAreNot(MinecraftServer server) {
        withLand(server, "build_trees", 53000, 41000, (level, faction, center) -> {
            BlockPos tree = center.offset(10, 0, 0), cabin = center.offset(-10, 0, 0);
            for (int y = 0; y < 4; y++) {
                level.setBlockAndUpdate(tree.above(y), Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(cabin.above(y), Blocks.OAK_LOG.defaultBlockState());
            }
            level.setBlock(tree.above(4), Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, false)
                    .setValue(LeavesBlock.DISTANCE, 1), Block.UPDATE_CLIENTS);
            level.setBlock(cabin.above(4), Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true), Block.UPDATE_CLIENTS);
            assertTrue(Ground.natural(level, tree, level.getBlockState(tree)));
            assertFalse(Ground.natural(level, cabin, level.getBlockState(cabin)));
            assertFalse(Ground.natural(level, cabin.above(4), level.getBlockState(cabin.above(4))));
            assertTrue(Ground.natural(level, center.below(), level.getBlockState(center.below())));
            assertFalse(Ground.natural(level, center, Blocks.OAK_PLANKS.defaultBlockState()));
            assertTrue(level.getBlockState(tree).is(BlockTags.LOGS));
        });
    }
}
