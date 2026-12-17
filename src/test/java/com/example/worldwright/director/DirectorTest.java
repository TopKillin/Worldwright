package com.example.worldwright.director;

import com.example.worldwright.ModAttachments;
import com.example.worldwright.TestWorld;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import com.example.worldwright.territory.Territories;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The director in a running game. There is no Mobwright here, so it spawns ordinary pigs in Mobwright's place
 * (pigs, because the test world may be peaceful). Each test cleans up after itself.
 */
@ExtendWith(EphemeralTestServerProvider.class)
class DirectorTest {
    private static final Roster PIGS_GUARD = new Roster(List.of(new Roster.Entry("minecraft:pig", 1, Set.of(Job.GARRISON), AnchorTier.CAMP)), "file");
    private static final Roster PIGS_RAID = new Roster(List.of(new Roster.Entry("minecraft:pig", 1, Set.of(Job.RAID), AnchorTier.CAMP)), "file");

    private static void useOrdinaryMobs() {
        Director.spawner = (level, id, position, yaw) -> {
            Entity entity = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(id)).create(level);
            if (entity == null) return null;
            entity.moveTo(position.x, position.y, position.z, yaw, 0);
            return level.addFreshEntity(entity) ? entity : null;
        };
    }

    /** Stone to stand on, with room above, so there are spots to spawn on wherever the test world is. */
    private static void platform(ServerLevel level, BlockPos center, int radius) {
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                level.setBlock(center.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
                for (int y = 0; y < 4; y++) level.setBlock(center.offset(x, y, z), Blocks.AIR.defaultBlockState(), 2);
            }
        }
    }

    /** Keeps the chunks around a spot loaded with their entities running, as they are around a real player. */
    private static void keepLoaded(MinecraftServer server, BlockPos center, boolean on) throws InterruptedException {
        TestWorld.run(server, () -> {
            for (int x = -1; x <= 1; x++)
                for (int z = -1; z <= 1; z++) server.overworld().setChunkForced((center.getX() >> 4) + x, (center.getZ() >> 4) + z, on);
        });
        if (!on) return;
        for (int i = 0; i < 200; i++) {
            if (TestWorld.call(server, () -> server.overworld().isPositionEntityTicking(center))) return;
            Thread.sleep(50);
        }
        fail("the chunks at " + center + " never started running");
    }

    private static ServerPlayer playerAt(ServerLevel level, BlockPos pos) {
        ServerPlayer player = FakePlayerFactory.getMinecraft(level);
        player.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        return player;
    }

    private static List<Entity> tagged(ServerLevel level, Anchor anchor) {
        List<Entity> found = new ArrayList<>();
        for (Entity entity : level.getAllEntities())
            if (entity.hasData(ModAttachments.DIRECTED) && entity.getData(ModAttachments.DIRECTED).anchor().equals(anchor.id())) found.add(entity);
        return found;
    }

    private static int count(ServerLevel level, Anchor anchor, Job job) {
        return Director.counts(level).getOrDefault(anchor.id(), Map.of()).getOrDefault(job, 0);
    }

    @Test
    void guardsComeUpToTheBudgetAndANewOwnerBringsItsOwn(MinecraftServer server) throws InterruptedException {
        BlockPos core = new BlockPos(52000, 100, 52000);
        keepLoaded(server, core, true);
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            useOrdinaryMobs();
            Faction first = Territories.createFaction(server, "dir_first", "First", Chronicle.COMMAND);
            Faction second = Territories.createFaction(server, "dir_second", "Second", Chronicle.COMMAND);
            Rosters.override(first.id(), PIGS_GUARD);
            Rosters.override(second.id(), PIGS_GUARD);
            platform(level, core, 14);
            TerritoryData data = TerritoryData.get(level);
            Anchor camp = Conflicts.found(level, core, "Pig Camp", first, AnchorTier.CAMP, true, Chronicle.COMMAND);
            data.setStrength(camp, 40);
            List<ServerPlayer> players = List.of(playerAt(level, core.east(30)));
            try {
                assertEquals(1, Director.pass(level, players, DirectorRules.DEFAULTS, 8), "one at a time");
                assertEquals(1, Director.pass(level, players, DirectorRules.DEFAULTS, 8));
                assertEquals(0, Director.pass(level, players, DirectorRules.DEFAULTS, 8), "40 strength keeps 2 guards");
                assertEquals(2, count(level, camp, Job.GARRISON));
                for (Entity guard : tagged(level, camp)) {
                    Directed directed = guard.getData(ModAttachments.DIRECTED);
                    assertEquals(first.id(), directed.faction());
                    assertTrue(guard.blockPosition().closerThan(core, 14), "by the core: " + guard.blockPosition());
                }

                data.setOwner(camp, second.id());
                assertEquals(0, count(level, camp, Job.GARRISON), "the old owner's guards no longer count");
                assertEquals(1, Director.pass(level, players, DirectorRules.DEFAULTS, 8));
                assertEquals(1, count(level, camp, Job.GARRISON));
                assertTrue(tagged(level, camp).stream().anyMatch(entity -> entity.getData(ModAttachments.DIRECTED).faction().equals(second.id())));

                assertEquals(0, Director.pass(level, players, DirectorRules.DEFAULTS, 0), "no spawns allowed, none come");
            } finally {
                tagged(level, camp).forEach(Entity::discard);
                Conflicts.remove(level, camp, Chronicle.COMMAND);
                Rosters.override(first.id(), null);
                Rosters.override(second.id(), null);
                Territories.removeFaction(server, first);
                Territories.removeFaction(server, second);
                Director.spawner = null;
            }
        });
        keepLoaded(server, core, false);
    }

    @Test
    void anEnemyAnchorSendsARaidingPartyAtTheCore(MinecraftServer server) throws InterruptedException {
        BlockPos target = new BlockPos(-52000, 100, 52000);
        keepLoaded(server, target.east(40), true);
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            useOrdinaryMobs();
            FactionRegistry registry = FactionRegistry.get(server);
            Faction raiders = Territories.createFaction(server, "dir_raiders", "Raiders", Chronicle.COMMAND);
            Faction victims = Territories.createFaction(server, "dir_victims", "Victims", Chronicle.COMMAND);
            registry.setEnemies(raiders, victims, true);
            Rosters.override(raiders.id(), PIGS_RAID);
            Rosters.override(victims.id(), Roster.EMPTY);
            platform(level, target.east(40), 12);
            TerritoryData data = TerritoryData.get(level);
            Anchor home = Conflicts.found(level, target.east(100), "Raider Hold", raiders, AnchorTier.OUTPOST, true, Chronicle.COMMAND);
            Anchor victim = Conflicts.found(level, target, "Victim Camp", victims, AnchorTier.CAMP, true, Chronicle.COMMAND);
            data.setStrength(home, 60);
            List<ServerPlayer> players = List.of(playerAt(level, target.west(10)));
            try {
                assertEquals(2, Director.pass(level, players, DirectorRules.DEFAULTS, 8), "60 strength sends 2");
                assertEquals(2, count(level, home, Job.RAID));
                for (Entity raider : tagged(level, home)) {
                    Directed directed = raider.getData(ModAttachments.DIRECTED);
                    assertEquals(Job.RAID, directed.job());
                    assertEquals(raiders.id(), directed.faction());
                    assertEquals(target, directed.target().orElseThrow());
                    assertTrue(raider.blockPosition().closerThan(target, 60), "they start near the target: " + raider.blockPosition());
                }
                assertTrue(Director.raidWait(level, home) > 0);
                assertEquals(0, Director.pass(level, players, DirectorRules.DEFAULTS, 8), "one party at a time");

                registry.setEnemies(raiders, victims, false);
                data.setOwner(victim, raiders.id());
                assertEquals(0, count(level, home, Job.RAID), "a party whose target is now its own faction's no longer counts");
            } finally {
                tagged(level, home).forEach(Entity::discard);
                Conflicts.remove(level, home, Chronicle.COMMAND);
                Conflicts.remove(level, victim, Chronicle.COMMAND);
                Rosters.override(raiders.id(), null);
                Rosters.override(victims.id(), null);
                Territories.removeFaction(server, raiders);
                Territories.removeFaction(server, victims);
                Director.spawner = null;
            }
        });
        keepLoaded(server, target.east(40), false);
    }

    @Test
    void ordinaryMonstersHoldBackOnlyInOwnedUncontestedLand(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            Faction faction = Territories.createFaction(server, "dir_hold", "Holders", Chronicle.COMMAND);
            BlockPos pos = new BlockPos(52000, 64, -52000);
            Anchor camp = Conflicts.found(level, pos, "Quiet Camp", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
            Simulation.runPass(level);
            TerritoryData data = TerritoryData.get(level);
            try {
                assertTrue(HoldBack.holdsBack(level, pos), "owned");
                assertFalse(HoldBack.holdsBack(level, pos.east(5000)), "nobody's land");
                data.setControl(data.cellOf(pos), faction.index(), true);
                assertFalse(HoldBack.holdsBack(level, pos), "contested");
            } finally {
                Conflicts.remove(level, camp, Chronicle.COMMAND);
                Territories.removeFaction(server, faction);
            }
        });
    }
}
