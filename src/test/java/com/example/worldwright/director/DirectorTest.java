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
    /** One harmless mob per rank, so a test can tell them apart: pig 1, cow 2, sheep 3, chicken 4, goat 5. */
    private static final Roster RANKED = new Roster(List.of(
            new Roster.Entry("minecraft:pig", 1, Set.of(Job.GARRISON, Job.RAID), AnchorTier.CAMP, 1),
            new Roster.Entry("minecraft:cow", 1, Set.of(Job.GARRISON, Job.RAID), AnchorTier.CAMP, 2),
            new Roster.Entry("minecraft:sheep", 1, Set.of(Job.GARRISON, Job.RAID), AnchorTier.CAMP, 3),
            new Roster.Entry("minecraft:chicken", 1, Set.of(Job.GARRISON, Job.RAID), AnchorTier.CAMP, 4),
            new Roster.Entry("minecraft:goat", 1, Set.of(Job.GARRISON, Job.RAID), AnchorTier.CAMP, 5)), "file");

    private static List<Integer> ranks(ServerLevel level, Anchor anchor) {
        return tagged(level, anchor).stream().filter(Entity::isAlive).map(entity -> entity.getData(ModAttachments.DIRECTED).rank())
                .sorted((a, b) -> b - a).toList();
    }

    private static List<Integer> guardRanks(ServerLevel level, Anchor anchor) {
        return tagged(level, anchor).stream().filter(Entity::isAlive).map(entity -> entity.getData(ModAttachments.DIRECTED))
                .filter(directed -> directed.job() == Job.GARRISON).map(Directed::rank).toList();
    }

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
            if (TestWorld.call(server, () -> {
                // All nine chunks, since spots to spawn on can fall in any of them.
                for (int x = -1; x <= 1; x++)
                    for (int z = -1; z <= 1; z++)
                        if (!server.overworld().isPositionEntityTicking(center.offset(x * 16, 0, z * 16))) return false;
                return true;
            })) return;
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
                assertEquals(3, Director.pass(level, players, DirectorRules.DEFAULTS, 8), "a camp is worth 3 points: 3 foot soldiers");
                assertEquals(3, count(level, home, Job.RAID));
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
    void aFortressBuysGuardsByRankAndTheSeatKeepsTheLeader(MinecraftServer server) throws InterruptedException {
        BlockPos core = new BlockPos(56000, 100, 56000);
        keepLoaded(server, core, true);
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            useOrdinaryMobs();
            Faction faction = Territories.createFaction(server, "dir_ranked", "Ranked", Chronicle.COMMAND);
            Rosters.override(faction.id(), RANKED);
            platform(level, core, 14);
            TerritoryData data = TerritoryData.get(level);
            Anchor fortress = Conflicts.found(level, core, "Rank Hold", faction, AnchorTier.FORTRESS, true, Chronicle.COMMAND);
            data.setStrength(fortress, 100);
            List<ServerPlayer> players = List.of(playerAt(level, core.east(30)));
            try {
                assertSame(fortress, Director.seat(data, faction.id()));
                assertEquals(9, Director.budgets(level, fortress, DirectorRules.DEFAULTS).get(Job.GARRISON), "8 guards and the leader");
                for (int i = 0; i < 9; i++) assertEquals(1, Director.pass(level, players, DirectorRules.DEFAULTS, 8), "pass " + i);
                assertEquals(0, Director.pass(level, players, DirectorRules.DEFAULTS, 8), "all there");
                assertEquals(List.of(5, 4, 3, 2, 1, 1, 1, 1, 1), ranks(level, fortress),
                        "20 points: a commander, a lieutenant, a rank 2 and soldiers, and the leader on top");

                Entity leader = tagged(level, fortress).stream()
                        .filter(entity -> entity.getData(ModAttachments.DIRECTED).rank() == Ranks.LEADER).findFirst().orElseThrow();
                leader.kill();
                assertEquals(0, Director.pass(level, players, DirectorRules.DEFAULTS, 8), "a killed leader isn't back at once");
                assertFalse(ranks(level, fortress).contains(Ranks.LEADER));
            } finally {
                tagged(level, fortress).forEach(Entity::discard);
                Conflicts.remove(level, fortress, Chronicle.COMMAND);
                Rosters.override(faction.id(), null);
                Territories.removeFaction(server, faction);
                Director.spawner = null;
            }
        });
        keepLoaded(server, core, false);
    }

    @Test
    void aSmallFactionCantAffordToRaidAVillage(MinecraftServer server) throws InterruptedException {
        BlockPos target = new BlockPos(-56000, 100, 56000);
        keepLoaded(server, target.east(40), true);
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            useOrdinaryMobs();
            FactionRegistry registry = FactionRegistry.get(server);
            Faction raiders = Territories.createFaction(server, "dir_poor", "Poor", Chronicle.COMMAND);
            Faction victims = Territories.createFaction(server, "dir_rich", "Rich", Chronicle.COMMAND);
            registry.setEnemies(raiders, victims, true);
            Rosters.override(raiders.id(), RANKED);
            Rosters.override(victims.id(), Roster.EMPTY);
            platform(level, target.east(40), 12);
            TerritoryData data = TerritoryData.get(level);
            Anchor home = Conflicts.found(level, target.east(100), "Poor Camp", raiders, AnchorTier.CAMP, true, Chronicle.COMMAND);
            Anchor village = Conflicts.found(level, target, "Rich Village", victims, AnchorTier.VILLAGE, true, Chronicle.COMMAND);
            data.setStrength(home, 40);
            List<ServerPlayer> players = List.of(playerAt(level, target.west(10)));
            try {
                assertEquals(0, Director.pass(level, players, DirectorRules.DEFAULTS, 8), "power 40 pays 4 points, a village needs 9");
                assertEquals(0, count(level, home, Job.RAID));

                Anchor second = Conflicts.found(level, target.east(160), "Poor Outpost", raiders, AnchorTier.OUTPOST, true, Chronicle.COMMAND);
                data.setStrength(second, 60);
                try {
                    assertEquals(6, Director.pass(level, players, DirectorRules.DEFAULTS, 8), "power 100 pays for it");
                    assertEquals(List.of(5, 3, 2, 1, 1, 1), ranks(level, home),
                            "a lieutenant and soldiers, and the leader, since the village is the enemy's seat");
                } finally {
                    Conflicts.remove(level, second, Chronicle.COMMAND);
                }
            } finally {
                tagged(level, home).forEach(Entity::discard);
                Conflicts.remove(level, home, Chronicle.COMMAND);
                Conflicts.remove(level, village, Chronicle.COMMAND);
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
    void theLeaderJoinsOnlyARaidOnTheEnemysSeat(MinecraftServer server) throws InterruptedException {
        BlockPos target = new BlockPos(-56000, 100, -56000);
        BlockPos middle = target.east(40);
        keepLoaded(server, middle, true);
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            useOrdinaryMobs();
            FactionRegistry registry = FactionRegistry.get(server);
            Faction raiders = Territories.createFaction(server, "dir_led", "Led", Chronicle.COMMAND);
            Faction victims = Territories.createFaction(server, "dir_seat", "Seat", Chronicle.COMMAND);
            registry.setEnemies(raiders, victims, true);
            Rosters.override(raiders.id(), RANKED);
            Rosters.override(victims.id(), Roster.EMPTY);
            platform(level, middle, 28);
            TerritoryData data = TerritoryData.get(level);
            Anchor home = Conflicts.found(level, target.east(60), "Led Camp", raiders, AnchorTier.CAMP, true, Chronicle.COMMAND);
            Anchor village = Conflicts.found(level, target, "Seat Village", victims, AnchorTier.VILLAGE, true, Chronicle.COMMAND);
            Anchor outpost = Conflicts.found(level, target.east(25), "Seat Outpost", victims, AnchorTier.OUTPOST, true, Chronicle.COMMAND);
            data.setStrength(home, 40);
            data.setStrength(village, 80);
            data.setStrength(outpost, 60);
            try {
                // The leader at home first: the camp is the raiders' seat.
                List<ServerPlayer> players = List.of(playerAt(level, home.pos().south(30)));
                assertEquals(1, Director.pass(level, players, DirectorRules.DEFAULTS, 1));
                assertEquals(List.of(5), ranks(level, home));
                Entity atHome = tagged(level, home).getFirst();

                Object came = Director.spawnByHand(level, home, Job.RAID, middle);
                assertInstanceOf(List.class, came, String.valueOf(came));
                assertEquals(List.of(5, 2, 1, 1, 1, 1), ranks(level, home), "the nearer outpost isn't the seat: no leader on that raid");
                assertTrue(atHome.isAlive(), "the leader stays home");
                tagged(level, home).stream().filter(entity -> entity != atHome).forEach(Entity::discard);

                Conflicts.remove(level, outpost, Chronicle.COMMAND);
                outpost = null;
                Director.spawnByHand(level, home, Job.RAID, middle);
                assertFalse(atHome.isAlive(), "the leader left home");
                List<Entity> party = tagged(level, home).stream().filter(Entity::isAlive).toList();
                assertEquals(List.of(5, 3, 2, 1, 1, 1), ranks(level, home), "the leader leads the party on the enemy's seat");
                for (Entity raider : party) assertEquals(Job.RAID, raider.getData(ModAttachments.DIRECTED).job());
                Director.pass(level, players, DirectorRules.DEFAULTS, 1);
                assertFalse(guardRanks(level, home).contains(Ranks.LEADER), "no second leader at home while they're out");

                Entity leader = party.stream().filter(entity -> entity.getData(ModAttachments.DIRECTED).rank() == Ranks.LEADER).findFirst().orElseThrow();
                leader.kill();
                tagged(level, home).forEach(Entity::discard);
                Director.spawnByHand(level, home, Job.RAID, middle);
                assertEquals(List.of(3, 2, 1, 1, 1), ranks(level, home), "a killed leader joins no raid until they're back");
                tagged(level, home).forEach(Entity::discard);
                Director.pass(level, players, DirectorRules.DEFAULTS, 1);
                assertFalse(guardRanks(level, home).contains(Ranks.LEADER), "nor are they back at home");
            } finally {
                tagged(level, home).forEach(Entity::discard);
                Conflicts.remove(level, home, Chronicle.COMMAND);
                Conflicts.remove(level, village, Chronicle.COMMAND);
                if (outpost != null) Conflicts.remove(level, outpost, Chronicle.COMMAND);
                Rosters.override(raiders.id(), null);
                Rosters.override(victims.id(), null);
                Territories.removeFaction(server, raiders);
                Territories.removeFaction(server, victims);
                Director.spawner = null;
            }
        });
        keepLoaded(server, middle, false);
    }

    @Test
    void reinforcementsArePaidByTheFactionsOtherAnchors(MinecraftServer server) throws InterruptedException {
        BlockPos core = new BlockPos(56000, 100, -56000);
        keepLoaded(server, core, true);
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            useOrdinaryMobs();
            Faction faction = Territories.createFaction(server, "dir_reinforced", "Reinforced", Chronicle.COMMAND);
            Rosters.override(faction.id(), RANKED);
            platform(level, core, 14);
            TerritoryData data = TerritoryData.get(level);
            Anchor fortress = Conflicts.found(level, core, "Besieged Hold", faction, AnchorTier.FORTRESS, true, Chronicle.COMMAND);
            Anchor camp = Conflicts.found(level, core.east(200), "Paying Camp", faction, AnchorTier.CAMP, true, Chronicle.COMMAND);
            data.setStrength(fortress, 100);
            data.setStrength(camp, 40);
            try {
                Object came = Director.spawnByHand(level, fortress, Job.REINFORCEMENT, core);
                assertInstanceOf(List.class, came, String.valueOf(came));
                assertEquals(List.of(4, 3), ranks(level, fortress), "the seat calls in 12 points: a commander and a lieutenant");
                for (Entity fighter : tagged(level, fortress)) {
                    assertEquals(Job.REINFORCEMENT, fighter.getData(ModAttachments.DIRECTED).job());
                    assertEquals(core, fighter.getData(ModAttachments.DIRECTED).target().orElseThrow());
                }
                assertEquals(16, camp.strength(), 0.01, "12 points cost the camp 24 strength");
                assertEquals(100, fortress.strength(), 0.01, "not the fortress itself");

                tagged(level, fortress).forEach(Entity::discard);
                Director.spawnByHand(level, fortress, Job.REINFORCEMENT, core);
                assertEquals(List.of(2, 1), ranks(level, fortress), "6 strength to spare pays only 3 points");
                assertEquals(10, camp.strength(), 0.01, "never below 10");
            } finally {
                tagged(level, fortress).forEach(Entity::discard);
                Conflicts.remove(level, fortress, Chronicle.COMMAND);
                Conflicts.remove(level, camp, Chronicle.COMMAND);
                Rosters.override(faction.id(), null);
                Territories.removeFaction(server, faction);
                Director.spawner = null;
            }
        });
        keepLoaded(server, core, false);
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
