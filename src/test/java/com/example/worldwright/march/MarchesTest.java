package com.example.worldwright.march;

import com.example.worldwright.ModAttachments;
import com.example.worldwright.TestWorld;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.director.Directed;
import com.example.worldwright.director.Director;
import com.example.worldwright.director.DirectorRules;
import com.example.worldwright.director.DirectorTestHooks;
import com.example.worldwright.director.Job;
import com.example.worldwright.director.Roster;
import com.example.worldwright.director.Rosters;
import com.example.worldwright.expansion.FactionSettings;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Territories;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Groups on the move, with ordinary animals in Mobwright's place. Each test has its own factions and corner of the world. */
@ExtendWith(EphemeralTestServerProvider.class)
class MarchesTest {
    private static final Set<Job> ALL = Set.of(Job.GARRISON, Job.PATROL, Job.RAID);
    private static final Roster RANKED = new Roster(List.of(
            new Roster.Entry("minecraft:pig", 1, ALL, AnchorTier.CAMP, 1),
            new Roster.Entry("minecraft:cow", 1, ALL, AnchorTier.CAMP, 2),
            new Roster.Entry("minecraft:sheep", 1, ALL, AnchorTier.CAMP, 3)), "file");
    private static final Roster LED = new Roster(List.of(
            new Roster.Entry("minecraft:pig", 1, ALL, AnchorTier.CAMP, 1),
            new Roster.Entry("minecraft:goat", 1, Set.of(Job.GARRISON), AnchorTier.CAMP, 5)), "file");
    private static final MarchRules RULES = MarchRules.DEFAULTS;

    /** Two enemy factions, taken out again with all they have. */
    private static final class Two {
        final MinecraftServer server;
        final ServerLevel level;
        final Faction a, b;

        Two(MinecraftServer server, String name, Roster roster) {
            this.server = server;
            level = server.overworld();
            a = Territories.createFaction(server, name + "_a", "A", Chronicle.COMMAND);
            b = Territories.createFaction(server, name + "_b", "B", Chronicle.COMMAND);
            FactionRegistry.get(server).setEnemies(a, b, true);
            Rosters.override(a.id(), roster);
            Rosters.override(b.id(), roster);
            DirectorTestHooks.useOrdinaryMobs();
        }

        Anchor anchor(Faction owner, BlockPos pos, AnchorTier tier, float strength, boolean core) throws Exception {
            Anchor anchor = Conflicts.found(level, pos, owner.name() + " at " + pos.getX(), owner, tier, core, Chronicle.COMMAND);
            TerritoryData.get(level).setStrength(anchor, strength);
            return anchor;
        }

        void close() {
            for (Entity entity : entities()) entity.discard();
            for (March march : MarchData.get(level).all())
                if (march.faction().equals(a.id()) || march.faction().equals(b.id())) MarchData.get(level).remove(march);
            for (Anchor anchor : List.copyOf(TerritoryData.get(level).anchors()))
                if (a.id().equals(anchor.owner()) || b.id().equals(anchor.owner())) Conflicts.remove(level, anchor, Chronicle.COMMAND);
            for (Faction faction : List.of(a, b)) {
                Rosters.override(faction.id(), null);
                Territories.removeFaction(server, faction);
            }
            DirectorTestHooks.stop();
        }

        List<Entity> entities() {
            List<Entity> found = new ArrayList<>();
            for (Entity entity : level.getAllEntities()) {
                if (!entity.isAlive() || !entity.hasData(ModAttachments.DIRECTED)) continue;
                Directed directed = entity.getData(ModAttachments.DIRECTED);
                if (directed.marching() && (directed.faction().equals(a.id()) || directed.faction().equals(b.id()))) found.add(entity);
            }
            return found;
        }

        void seconds(int seconds, ServerPlayer... players) {
            for (int i = 0; i < seconds; i++) Marches.step(level, List.of(players), RULES);
        }
    }

    private interface Body { void run(Two two) throws Exception; }

    private static void with(MinecraftServer server, String name, Roster roster, Body body) {
        TestWorld.run(server, () -> {
            Two two = new Two(server, name, roster);
            try {
                body.run(two);
            } finally {
                two.close();
            }
        });
    }

    private static void floor(ServerLevel level, BlockPos center, int radius) {
        for (int x = -radius; x <= radius; x++)
            for (int z = -radius; z <= radius; z++) {
                level.setBlock(center.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
                for (int y = 0; y < 4; y++) level.setBlock(center.offset(x, y, z), Blocks.AIR.defaultBlockState(), 2);
            }
    }

    private static ServerPlayer playerAt(ServerLevel level, BlockPos pos) {
        ServerPlayer player = FakePlayerFactory.getMinecraft(level);
        player.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        return player;
    }

    @Test
    void aPatrolTravelsUnseenThereAndBack(MinecraftServer server) {
        with(server, "mar_patrol", RANKED, two -> {
            Anchor home = two.anchor(two.a, new BlockPos(70000, 100, 70000), AnchorTier.VILLAGE, 60, false);
            Anchor other = two.anchor(two.a, new BlockPos(70300, 100, 70000), AnchorTier.CAMP, 30, false);
            March march = Orders.give(two.level, two.a, RULES, March.Kind.PATROL);
            assertNotNull(march);
            assertEquals(March.Kind.PATROL, march.kind());
            Anchor from = march.home().equals(home.id()) ? home : other, to = from == home ? other : home;
            float before = from == home ? 60 : 30;
            assertEquals(before - march.points() * Marches.STRENGTH_PER_POINT, from.strength(), 0.01, "its home pays");
            assertTrue(Orders.options(two.level, two.a, RULES).stream().noneMatch(order -> order.kind() == March.Kind.PATROL), "one patrol at a time");

            two.seconds(50);
            assertEquals(150, Director.horizontal(from.pos(), march.pos()), 3, "3 blocks a second");
            assertFalse(march.seen());
            two.seconds(52);
            assertTrue(march.returning(), "it got to " + to.name() + " and turned back");
            two.seconds(102);
            assertTrue(MarchData.get(two.level).of(two.a.id()).isEmpty(), "home again");
            assertEquals(before, from.strength(), 0.01, "and its strength with it");
            assertTrue(two.entities().isEmpty(), "nobody was near, so nothing was spawned");
        });
    }

    @Test
    void aFactionChoosesWhatItNeedsMost(MinecraftServer server) {
        with(server, "mar_choose", RANKED, two -> {
            Anchor home = two.anchor(two.a, new BlockPos(-70000, 100, 70000), AnchorTier.FORTRESS, 100, false);
            Anchor weak = two.anchor(two.a, new BlockPos(-69700, 100, 70000), AnchorTier.VILLAGE, 50, false);
            // An enemy camp close by with one guard, and a full fortress far off that they can't beat.
            Anchor easy = two.anchor(two.b, new BlockPos(-70200, 100, 70000), AnchorTier.CAMP, 20, true);
            Anchor hard = two.anchor(two.b, new BlockPos(-70900, 100, 70000), AnchorTier.CAPITAL, 100, true);
            List<Orders.Order> options = Orders.options(two.level, two.a, RULES);
            assertEquals(March.Kind.RAID, options.getFirst().kind(), "better than a patrol");
            assertSame(easy, options.getFirst().to());
            assertTrue(options.stream().noneMatch(order -> order.to() == hard), "too strong for them");

            // An own place in need comes first.
            Conflicts.raid(two.level, weak, two.b, Chronicle.COMMAND);
            options = Orders.options(two.level, two.a, RULES);
            assertEquals(March.Kind.HELP, options.getFirst().kind());
            assertSame(weak, options.getFirst().to());
            float before = weak.strength();
            March help = Orders.give(two.level, two.a, RULES, null);
            assertEquals(6, help.points(), "2 points a level for a village");
            two.seconds(105);
            assertEquals(before + 12, weak.strength(), 0.01, "they joined it");

            // A poor place gets supplies, and what is carried leaves home with them.
            float had = home.strength(), poor = weak.strength();
            March supply = Orders.give(two.level, two.a, RULES, March.Kind.SUPPLY);
            if (poor < 80 * Orders.POOR) {
                assertNotNull(supply);
                assertEquals(had - supply.cargo() - supply.points() * 2, home.strength(), 0.01);
            } else assertNull(supply);
        });
    }

    @Test
    void settingsAndLimitsKeepGroupsAtHome(MinecraftServer server) {
        List<String> problems = new ArrayList<>();
        assertTrue(FactionSettings.parse("{}", problems).marches());
        assertFalse(FactionSettings.parse("{\"expands\": false}", problems).marches(), "a faction that players run");
        assertTrue(FactionSettings.parse("{\"expands\": false, \"marches\": true}", problems).marches());
        assertTrue(problems.isEmpty(), problems.toString());
        with(server, "mar_limit", RANKED, two -> {
            two.anchor(two.a, new BlockPos(75000, 100, 70000), AnchorTier.VILLAGE, 60, false);
            two.anchor(two.a, new BlockPos(75300, 100, 70000), AnchorTier.VILLAGE, 60, false);
            assertFalse(Orders.options(two.level, two.a, RULES).isEmpty());
            assertTrue(Orders.options(two.level, two.a, new MarchRules(true, 600, 0, 1024, 3, true)).isEmpty());
            assertTrue(Orders.options(two.level, two.a, new MarchRules(true, 600, 3, 100, 3, true)).isEmpty(), "out of range");
        });
    }

    @Test
    void anUnseenRaidIsDecidedByNumbers(MinecraftServer server) {
        assertEquals(0.5, Marches.chance(4, 4), 0.001);
        assertTrue(Marches.chance(8, 4) > 0.75 && Marches.chance(2, 8) < 0.1);
        with(server, "mar_battle", RANKED, two -> {
            TerritoryData data = TerritoryData.get(two.level);
            Anchor home = two.anchor(two.a, new BlockPos(70000, 100, -70000), AnchorTier.FORTRESS, 100, false);
            Anchor strong = two.anchor(two.b, new BlockPos(70200, 100, -70000), AnchorTier.VILLAGE, 80, false);
            Anchor weak = two.anchor(two.b, new BlockPos(70400, 100, -70000), AnchorTier.CAMP, 20, false);
            Anchor placed = two.anchor(two.b, new BlockPos(70600, 100, -70000), AnchorTier.CAMP, 20, true);
            // Far more attackers than there are guards, so they win nearly every time.
            assertEquals(AnchorState.RAIDED, fight(two, home, strong, true).state());
            assertEquals(two.b.id(), strong.owner(), "a strong place is raided first");
            assertEquals(50, strong.strength(), 0.01);
            assertEquals(two.a.id(), fight(two, home, weak, true).owner(), "a weak one is captured");
            assertEquals(two.b.id(), fight(two, home, placed, true).owner(), "never one that a player placed");
            assertEquals(AnchorState.RAIDED, placed.state());

            // Its faction's last place isn't taken unseen either.
            Conflicts.remove(two.level, placed, Chronicle.COMMAND);
            fight(two, home, strong, true);
            assertEquals(two.b.id(), strong.owner(), "the last one");

            // A lost raid costs most of the group, and little to the place.
            data.setStrength(strong, 80);
            data.setState(strong, AnchorState.ACTIVE, Anchor.NONE);
            float before = strong.strength();
            fight(two, home, strong, false);
            assertTrue(strong.strength() < before && strong.strength() > before - 10, "" + strong.strength());
        });
    }

    /** Fights until it goes the way asked for, each time with a new group: a huge one to win, a lone pig to lose. */
    private static Anchor fight(Two two, Anchor from, Anchor target, boolean win) {
        for (int i = 0; i < 200; i++) {
            float strength = target.strength();
            March march = new March("test", two.a.id(), March.Kind.RAID, from.id(), target.id(), target.pos());
            for (int n = 0; n < (win ? 60 : 1); n++) march.members.add(new March.Member("minecraft:pig", 1));
            if (Marches.battle(two.level, march, target, two.a, RULES, RandomSource.create(i)) == win) {
                if (win) assertTrue(march.members().size() > 20, "winners mostly live");
                return target;
            }
            TerritoryData.get(two.level).setStrength(target, strength);
            if (!win) fail("a lone pig beat a village"); // about 1 in 80 with this seed; seeds are fixed
        }
        return fail("never happened");
    }

    @Test
    void theLeaderIsAwayWhileMarching(MinecraftServer server) {
        with(server, "mar_leader", LED, two -> {
            Anchor home = two.anchor(two.a, new BlockPos(-70000, 100, -70000), AnchorTier.FORTRESS, 100, true);
            Anchor seat = two.anchor(two.b, new BlockPos(-69800, 100, -70000), AnchorTier.CAMP, 20, true);
            assertTrue(Director.leaderAtHome(two.level, two.a.id()));
            March march = Orders.give(two.level, two.a, RULES, March.Kind.RAID);
            assertNotNull(march);
            assertEquals(seat.id(), march.target());
            assertTrue(march.hasLeader(), "against the enemy's seat");
            assertFalse(Director.leaderAtHome(two.level, two.a.id()));
            assertTrue(Director.raidWait(two.level, home) > 0, "it waits before its next raid");
            assertEquals(100 - march.points() * 2, home.strength(), 0.01, "the leader goes for free");
        });
    }

    @Test
    void groupsAreSavedAndLoaded(MinecraftServer server) {
        with(server, "mar_save", RANKED, two -> {
            two.anchor(two.a, new BlockPos(80000, 100, 70000), AnchorTier.VILLAGE, 80, false);
            two.anchor(two.a, new BlockPos(80500, 100, 70000), AnchorTier.VILLAGE, 80, false);
            March march = Orders.give(two.level, two.a, RULES, March.Kind.PATROL);
            two.seconds(20);
            march.members.getFirst().health = 0.5f;
            march.cargo = 7;
            march.tag = "seen";
            MarchData loaded = MarchData.load(MarchData.get(two.level).save(new CompoundTag(), server.registryAccess()), server.registryAccess());
            March copy = loaded.of(two.a.id()).getFirst();
            assertEquals(march.pos(), copy.pos());
            assertEquals(march.kind(), copy.kind());
            assertEquals(march.goal(), copy.goal());
            assertEquals(march.members().stream().map(member -> member.id).toList(), copy.members().stream().map(member -> member.id).toList());
            assertEquals(0.5f, copy.members().getFirst().health());
            assertEquals(7, copy.cargo());
            assertFalse(copy.seen(), "after a restart it starts out unseen, and its old mobs don't count");
            assertNotEquals(march.id(), loaded.newId());
            march.tag = null;
        });
    }

    @Test
    void itsMembersStandInTheWorldNearPlayersAndWalk(MinecraftServer server) throws Exception {
        BlockPos middle = new BlockPos(-80000, 100, 80000);
        DirectorTestHooks.keepLoaded(server, middle, 3, true);
        Two[] shared = new Two[1];
        March[] marching = new March[1];
        try {
            TestWorld.run(server, () -> {
                Two two = shared[0] = new Two(server, "mar_seen", RANKED);
                floor(two.level, middle, 44);
                two.anchor(two.a, middle.west(400), AnchorTier.VILLAGE, 80, false);
                two.anchor(two.a, middle.east(400), AnchorTier.CAMP, 30, false);
                March march = marching[0] = new March(MarchData.get(two.level).newId(), two.a.id(), March.Kind.PATROL,
                        TerritoryData.get(two.level).anchorAt(middle.west(400)).id(), TerritoryData.get(two.level).anchorAt(middle.east(400)).id(), middle.west(30));
                for (String id : List.of("minecraft:sheep", "minecraft:cow", "minecraft:pig")) march.members.add(new March.Member(id, 1));
                MarchData.get(two.level).add(march);

                // The test server has mob spawning off: then a group stays unseen, however near a player is.
                var spawning = two.level.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DOMOBSPAWNING);
                assertFalse(spawning.get());
                two.seconds(1, playerAt(two.level, middle.south(40)));
                assertFalse(march.seen());
                spawning.set(true, server);
                two.seconds(1, playerAt(two.level, middle.south(40)));
                assertTrue(march.seen(), "a player is near");
                assertEquals(Set.of("sheep", "cow", "pig"), Set.copyOf(two.entities().stream()
                        .map(entity -> net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath()).toList()),
                        "just who is in it");

                // The director leaves them alone, however far away players are.
                Director.pass(two.level, List.of(), DirectorRules.DEFAULTS, 8);
                assertEquals(3, two.entities().size());
            });
            double start = marching[0].x;
            for (int i = 0; i < 16; i++) {
                Thread.sleep(500);
                TestWorld.run(server, () -> shared[0].seconds(1, playerAt(shared[0].level, middle.south(40))));
                if (marching[0].x > start + 6) break;
            }
            TestWorld.run(server, () -> {
                Two two = shared[0];
                March march = marching[0];
                assertTrue(march.x > start + 6, "they walk toward the other anchor: from " + start + " to " + march.x);

                // One dies, one is hurt. The players leave, and the two that are left go on unseen.
                LivingEntity dead = (LivingEntity) two.level.getEntity(march.members.get(2).entity);
                dead.kill();
                assertEquals(2, march.members().size(), "the dead are gone from the group");
                LivingEntity hurt = (LivingEntity) two.level.getEntity(march.members.get(1).entity);
                hurt.setHealth(hurt.getMaxHealth() / 2);
                String old = march.tag;
                Entity left = two.level.getEntity(march.members.get(0).entity);
                two.seconds(1, playerAt(two.level, middle.south(1000)));
                assertFalse(march.seen());
                assertTrue(two.entities().isEmpty());
                assertEquals(0.5, march.members().get(1).health(), 0.01);
                assertNull(MarchData.get(two.level).byTag(old), "a leftover with the old tag belongs to nobody");
                assertTrue(left.isRemoved());

                two.seconds(1, playerAt(two.level, middle.south(40)));
                assertEquals(2, two.entities().size(), "the same two again");
                LivingEntity again = (LivingEntity) two.level.getEntity(march.members.get(1).entity);
                assertEquals(again.getMaxHealth() / 2, again.getHealth(), 0.6, "still hurt");
            });
        } finally {
            TestWorld.run(server, () -> {
                server.overworld().getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DOMOBSPAWNING).set(false, server);
                if (shared[0] != null) shared[0].close();
            });
            DirectorTestHooks.keepLoaded(server, middle, 3, false);
        }
    }

    /** As under low branches, which only leave a way out at the back. */
    @Test
    void theyGoBackOutOfADeadEnd(MinecraftServer server) throws Exception {
        BlockPos middle = new BlockPos(80000, 100, -80000);
        DirectorTestHooks.keepLoaded(server, middle, 2, true);
        try {
            TestWorld.run(server, () -> {
                ServerLevel level = server.overworld();
                floor(level, middle, 24);
                // A narrow alley, closed ahead and open at the back, too long to see a way around from inside.
                for (int y = 0; y < 4; y++)
                    for (int x = -8; x <= 1; x++)
                        for (int z = -1; z <= 1; z++)
                            if (z != 0 || x == 1) level.setBlock(middle.offset(x, y, z), Blocks.STONE.defaultBlockState(), 2);
                var cow = net.minecraft.world.entity.EntityType.COW.create(level);
                cow.moveTo(middle.getX() + 0.5, middle.getY(), middle.getZ() + 0.5);
                cow.setOnGround(true);
                assertTrue(Marches.send(level, cow, middle.east(300)), "a way around");
                assertTrue(cow.getNavigation().getPath().getEndNode().x < middle.getX() - 5, "back out: " + cow.getNavigation().getPath().getEndNode());
                // In the open it goes straight on.
                cow.moveTo(middle.getX() + 4.5, middle.getY(), middle.getZ() + 0.5);
                cow.setOnGround(true);
                assertFalse(Marches.send(level, cow, middle.east(300)));
                assertTrue(cow.getNavigation().getPath().getEndNode().x > middle.getX() + 10);
            });
        } finally {
            DirectorTestHooks.keepLoaded(server, middle, 2, false);
        }
    }
}
