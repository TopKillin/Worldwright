package com.example.worldwright.travel;

import com.example.worldwright.ModAttachments;
import com.example.worldwright.TestWorld;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.director.DirectorTestHooks;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Territories;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(EphemeralTestServerProvider.class)
class TravelersTest {
    private static final Travelers.Rules RULES = new Travelers.Rules(true, "minecraft:villager", 3 * Travelers.DAY, 12000, 3, 1536,
            10 * Travelers.DAY);

    private interface Work {
        void run(ServerLevel level, Faction faction, FakePlayer player, BlockPos center) throws Exception;
    }

    private static void withPlayer(MinecraftServer server, String id, int x, int z, Work work) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            Faction faction = Territories.createFaction(server, id, "The " + id, Chronicle.COMMAND);
            FakePlayer player = FakePlayerFactory.get(level, new GameProfile(UUID.nameUUIDFromBytes(id.getBytes()), id));
            player.setData(ModAttachments.RUMOURS, Rumours.NONE);
            BlockPos center = new BlockPos(x, 100, z);
            player.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
            try {
                work.run(level, faction, player, center);
            } finally {
                Territories.removeFaction(server, faction, Chronicle.COMMAND);
            }
        });
    }

    private static Anchor found(ServerLevel level, Faction faction, BlockPos pos, String name) throws Conflicts.ConflictException {
        return Conflicts.found(level, pos, name, faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
    }

    private static List<String> names(List<Travelers.Rumour> rumours) {
        List<String> names = new ArrayList<>();
        for (Travelers.Rumour rumour : rumours) names.add(rumour.anchor().name());
        return names;
    }

    @Test
    void bearingsAndTimes() {
        assertEquals("north", Travelers.bearing(0, -10));
        assertEquals("south-east", Travelers.bearing(10, 10));
        assertEquals("west", Travelers.bearing(-10, 1));
        assertEquals("today", Travelers.ago(100));
        assertEquals("yesterday", Travelers.ago(Travelers.DAY + 5));
        assertEquals("3 days ago", Travelers.ago(3 * Travelers.DAY));
    }

    @Test
    void freshNewsComesFirstAndNothingIsToldTwice(MinecraftServer server) {
        withPlayer(server, "travel_news", 61000, 61000, (level, faction, player, center) -> {
            Anchor near = found(level, faction, center.offset(200, 0, 0), "Near Camp");
            Anchor far = found(level, faction, center.offset(0, 0, -900), "Far Camp");
            Anchor beyond = found(level, faction, center.offset(5000, 0, 0), "Beyond Camp");
            // Long ago: not news any more, but the player hasn't heard of them.
            News.get(level).forget(near.id());
            News.get(level).forget(far.id());
            Anchor fresh = found(level, faction, center.offset(-600, 0, 0), "Fresh Camp");
            try {
                List<Travelers.Rumour> rumours = Travelers.rumours(level, player, RULES);
                assertEquals(List.of("Fresh Camp", "Near Camp", "Far Camp"), names(rumours), "news first, then nearest; nothing out of range");
                assertNotNull(rumours.getFirst().news());
                assertEquals("west", rumours.getFirst().bearing());

                Entity traveler = EntityType.VILLAGER.create(level);
                List<Component> said = Travelers.talk(level, player, traveler, new Travelers.Rules(true, "x", 1, 1, 2, 1536, 10 * Travelers.DAY));
                assertEquals(4, said.size(), "a greeting, two rumours and the map hint");
                assertTrue(said.get(1).getString().contains("Fresh Camp"));
                assertTrue(said.get(1).getString().contains("Founded today"), said.get(1).getString());
                assertTrue(said.get(1).getString().contains("about 600 blocks west"), said.get(1).getString());
                assertEquals(List.of("Far Camp"), names(Travelers.rumours(level, player, RULES)), "what was told isn't told again");

                Travelers.talk(level, player, traveler, RULES);
                assertTrue(Travelers.rumours(level, player, RULES).isEmpty());
                assertTrue(Travelers.talk(level, player, traveler, RULES).getFirst().getString().contains("That's all"));

                // Something new happens at a camp they know: it's news again.
                Faction rival = Territories.createFaction(server, "travel_rival", "Rivals", Chronicle.COMMAND);
                FactionRegistry.get(server).setEnemies(faction, rival, true);
                try {
                    // A little later than they heard about it.
                    server.getWorldData().overworldData().setGameTime(level.getGameTime() + 20);
                    Conflicts.raid(level, near, rival, Chronicle.COMMAND);
                    List<Travelers.Rumour> again = Travelers.rumours(level, player, RULES);
                    assertEquals(List.of("Near Camp"), names(again));
                } finally {
                    Territories.removeFaction(server, rival, Chronicle.COMMAND);
                }
            } finally {
                for (Anchor anchor : List.of(near, far, beyond, fresh)) Conflicts.remove(level, anchor, Chronicle.COMMAND);
            }
        });
    }

    @Test
    void ruinsAreNewsOnlyWhileTheirFallIs(MinecraftServer server) {
        withPlayer(server, "travel_ruins", 63000, 61000, (level, faction, player, center) -> {
            Anchor ruin = found(level, faction, center.offset(300, 0, 0), "Old Camp");
            try {
                Conflicts.raze(level, ruin, null, Chronicle.COMMAND);
                List<Travelers.Rumour> rumours = Travelers.rumours(level, player, RULES);
                assertEquals(List.of("Old Camp"), names(rumours));
                String said = Travelers.describe(rumours.getFirst(), FactionRegistry.get(server), level.getGameTime()).getString();
                assertTrue(said.startsWith("The ruins of Old Camp"), said);
                assertTrue(said.contains("Ruined today"), said);
                News.get(level).forget(ruin.id());
                assertTrue(Travelers.rumours(level, player, RULES).isEmpty(), "an old ruin isn't news");
            } finally {
                Conflicts.remove(level, ruin, Chronicle.COMMAND);
            }
        });
    }

    @Test
    void travelersComeWhenDueAndLeaveWhenTheirTimeIsUp(MinecraftServer server) throws InterruptedException {
        BlockPos spot = new BlockPos(65000, 100, 61000);
        DirectorTestHooks.keepLoaded(server, spot, 3, true);
        try {
            visits(server);
        } finally {
            DirectorTestHooks.keepLoaded(server, spot, 3, false);
        }
    }

    private static void visits(MinecraftServer server) {
        withPlayer(server, "travel_visit", 65000, 61000, (level, faction, player, center) -> {
            for (int x = -40; x <= 40; x++) {
                for (int z = -40; z <= 40; z++) {
                    level.setBlock(center.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
                    for (int y = 0; y < 3; y++) level.setBlock(center.offset(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
            Anchor camp = found(level, faction, center.offset(400, 0, 0), "Visit Camp");
            DirectorTestHooks.useOrdinaryMobs();
            Entity traveler = null;
            try {
                assertNull(Travelers.nearby(level, player.position(), Travelers.ANOTHER_NEAR));
                Travelers.visit(level, player, RULES);
                long next = player.getData(ModAttachments.RUMOURS).nextVisit();
                assertTrue(next > level.getGameTime(), "the first one waits");
                assertNull(Travelers.nearby(level, player.position(), Travelers.ANOTHER_NEAR));

                player.setData(ModAttachments.RUMOURS, player.getData(ModAttachments.RUMOURS).withNextVisit(level.getGameTime()));
                Travelers.visit(level, player, RULES);
                traveler = Travelers.nearby(level, player.position(), Travelers.ANOTHER_NEAR);
                assertNotNull(traveler, "due and with news: one comes");
                assertTrue(traveler.distanceTo(player) >= Travelers.MIN_DISTANCE - 1);

                // It may stand anywhere from 16 to 32 blocks out; bring it within sight.
                traveler.moveTo(player.getX() + 4, player.getY(), player.getZ());
                traveler.setData(ModAttachments.TRAVELER, level.getGameTime() - 1);
                Travelers.leave(level, List.of(player));
                assertTrue(traveler.isAlive(), "waits while a player is watching");
                traveler.setData(ModAttachments.TRAVELER, level.getGameTime() - Travelers.LATE_TICKS);
                Travelers.leave(level, List.of(player));
                assertFalse(traveler.isAlive(), "but not forever");
            } finally {
                DirectorTestHooks.stop();
                if (traveler != null) traveler.discard();
                Conflicts.remove(level, camp, Chronicle.COMMAND);
            }
        });
    }
}
