package com.example.worldwright.anchor;

import com.example.worldwright.TestWorld;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import com.example.worldwright.territory.Territories;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** Conflict events, fallen factions and the chronicle, in a running game. Each test cleans up after itself. */
@ExtendWith(EphemeralTestServerProvider.class)
class ConflictsTest {

    private static List<String> types(ServerLevel level, Predicate<JsonObject> filter) {
        return Chronicle.read(level).stream().filter(filter).map(entry -> Chronicle.string(entry, "type")).toList();
    }

    /** The "done when" of build step 3: found → raid → capture → raze → reclaim, played out and read back. */
    @Test
    void theWholeStory(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            FactionRegistry registry = FactionRegistry.get(server);
            Faction ashen = Territories.createFaction(server, "story_ashen", "Ashen Empire", Chronicle.COMMAND);
            Faction north = Territories.createFaction(server, "story_north", "Northern Alliance", Chronicle.COMMAND);
            TerritoryData data = TerritoryData.get(level);
            long start = level.getGameTime();

            Anchor fort = Conflicts.found(level, new BlockPos(20000, 64, 20000), "Fort Ashfall", ashen, AnchorTier.FORTRESS, false, Chronicle.COMMAND);
            assertEquals(ConflictRules.DEFAULTS.foundStrength(), fort.strength());
            assertEquals(AnchorState.ACTIVE, fort.state());
            data.setStrength(fort, 80);

            Conflicts.raid(level, fort, north, Chronicle.COMMAND);
            assertEquals(50, fort.strength());
            assertEquals(AnchorState.RAIDED, fort.state());
            assertEquals(start + ConflictRules.DAY, fort.stateUntil());
            assertEquals("story_ashen", fort.owner(), "a raid does not change the owner");

            Conflicts.capture(level, fort, north, Chronicle.COMMAND);
            assertEquals("story_north", fort.owner());
            assertEquals(25, fort.strength(), "keeps half");
            assertEquals(AnchorState.CAPTURED, fort.state());
            assertTrue(ashen.isFallen(), "its only anchor is gone");
            var tooSoon = assertThrows(Conflicts.ConflictException.class, () -> Conflicts.capture(level, fort, ashen, Chronicle.COMMAND));
            assertTrue(tooSoon.getMessage().contains("captured recently"));
            assertThrows(Conflicts.ConflictException.class, () -> Conflicts.raid(level, fort, north, Chronicle.COMMAND),
                    "can't raid your own anchor");

            Conflicts.raze(level, fort, ashen, Chronicle.COMMAND);
            assertNull(fort.owner());
            assertEquals(0, fort.strength());
            assertEquals(AnchorState.RUINED, fort.state());
            assertTrue(north.isFallen());
            assertThrows(Conflicts.ConflictException.class, () -> Conflicts.raid(level, fort, ashen, Chronicle.COMMAND));
            assertThrows(Conflicts.ConflictException.class, () -> Conflicts.capture(level, fort, ashen, Chronicle.COMMAND));
            assertThrows(Conflicts.ConflictException.class, () -> Conflicts.raze(level, fort, ashen, Chronicle.COMMAND));

            Conflicts.reclaim(level, fort, ashen, Chronicle.COMMAND);
            assertEquals("story_ashen", fort.owner());
            assertEquals(ConflictRules.DEFAULTS.reclaimStrength(), fort.strength());
            assertEquals(AnchorState.CAPTURED, fort.state());
            assertFalse(ashen.isFallen(), "back on its feet");
            assertThrows(Conflicts.ConflictException.class, () -> Conflicts.reclaim(level, fort, north, Chronicle.COMMAND),
                    "only ruins can be reclaimed");
            assertThrows(Conflicts.ConflictException.class, () -> Conflicts.capture(level, fort, north, Chronicle.COMMAND),
                    "a reclaimed ruin is safe from capture for the cooldown");

            assertEquals(List.of("found", "raid", "capture", "raze", "reclaim"),
                    types(level, entry -> "fort_ashfall".equals(Chronicle.string(entry, "anchor"))));
            JsonObject capture = Chronicle.read(level).stream()
                    .filter(entry -> "capture".equals(Chronicle.string(entry, "type")) && "fort_ashfall".equals(Chronicle.string(entry, "anchor")))
                    .findFirst().orElseThrow();
            assertEquals("story_north", Chronicle.string(capture, "faction"));
            assertEquals("story_ashen", Chronicle.string(capture, "from"));
            assertEquals("Fort Ashfall", Chronicle.string(capture, "name"));
            assertTrue(Chronicle.touches(capture, data.cellOf(fort.pos())));
            assertEquals(List.of("faction_created", "faction_fallen", "faction_restored"),
                    types(level, entry -> "story_ashen".equals(Chronicle.string(entry, "faction")) && Chronicle.string(entry, "type").startsWith("faction")));

            Conflicts.remove(level, fort, Chronicle.COMMAND);
            Territories.removeFaction(server, ashen);
            Territories.removeFaction(server, north);
            assertNull(registry.get("story_ashen"));
        });
    }

    @Test
    void noFoundingInEnemyLand(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            FactionRegistry registry = FactionRegistry.get(server);
            Faction red = Territories.createFaction(server, "land_red", "Red", Chronicle.COMMAND);
            Faction blue = Territories.createFaction(server, "land_blue", "Blue", Chronicle.COMMAND);
            Faction green = Territories.createFaction(server, "land_green", "Green", Chronicle.COMMAND);
            registry.setEnemies(red, blue, true);
            TerritoryData data = TerritoryData.get(level);
            BlockPos spot = new BlockPos(-20000, 64, 20000);
            long cell = data.cellOf(spot);
            data.setInfluence(cell, red.index(), 60);
            data.setControl(cell, red.index(), false);

            var refused = assertThrows(Conflicts.ConflictException.class,
                    () -> Conflicts.found(level, spot, "Blue Camp", blue, AnchorTier.CAMP, false, Chronicle.COMMAND));
            assertTrue(refused.getMessage().contains("enemy"));
            Anchor greenCamp = Conflicts.found(level, spot, "Green Camp", green, AnchorTier.CAMP, false, Chronicle.COMMAND);
            assertNotNull(greenCamp, "a faction that isn't an enemy may settle there");

            Conflicts.remove(level, greenCamp, Chronicle.COMMAND);
            for (Faction faction : List.of(red, blue, green)) Territories.removeFaction(server, faction);
            assertNull(data.cell(cell));
        });
    }

    @Test
    void longFallenFactionsAreRemovedButMobwrightOnesStay(MinecraftServer server) {
        TestWorld.run(server, () -> {
            FactionRegistry registry = FactionRegistry.get(server);
            long now = server.overworld().getGameTime();
            long allowed = ConflictRules.DEFAULTS.fallenTicks();
            Faction old = Territories.createFaction(server, "fallen_old", "Old", Chronicle.COMMAND);
            Faction recent = Territories.createFaction(server, "fallen_recent", "Recent", Chronicle.COMMAND);
            Faction imported = Territories.createFaction(server, "fallen_imported", "Imported", Chronicle.COMMAND);
            registry.setFallenSince(old, now - allowed - 10);
            registry.setFallenSince(recent, now - allowed + ConflictRules.DAY);
            registry.setFallenSince(imported, now - allowed - 10);
            registry.setSource(imported, Faction.Source.MOBWRIGHT);

            assertEquals(1, Territories.removeLongFallen(server));
            assertNull(registry.get("fallen_old"));
            assertNotNull(registry.get("fallen_recent"));
            assertNotNull(registry.get("fallen_imported"));
            assertEquals(List.of("faction_created", "faction_removed"),
                    types(server.overworld(), entry -> "fallen_old".equals(Chronicle.string(entry, "faction"))));

            Territories.removeFaction(server, recent);
            Territories.removeFaction(server, imported);
        });
    }

    @Test
    void passesLogCellsGainedAndLost(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            Faction faction = Territories.createFaction(server, "pass_log", "Pass Log", Chronicle.COMMAND);
            Anchor camp = Conflicts.found(level, new BlockPos(0, 64, -20000), "Log Camp", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
            TerritoryData.get(level).setStrength(camp, 40);
            Simulation.runPass(level);

            JsonObject gained = Chronicle.read(level).stream()
                    .filter(entry -> "cells_gained".equals(Chronicle.string(entry, "type")) && "pass_log".equals(Chronicle.string(entry, "faction")))
                    .findFirst().orElseThrow();
            assertEquals(1, Chronicle.number(gained, "count"), "a camp at 40 claims only its own cell; its neighbors get 20");
            assertTrue(Chronicle.touches(gained, TerritoryData.get(level).cellOf(camp.pos())));

            Conflicts.raze(level, camp, null, Chronicle.COMMAND);
            for (int i = 0; i < 40; i++) Simulation.runPass(level);
            assertTrue(types(level, entry -> "pass_log".equals(Chronicle.string(entry, "faction"))).contains("cells_lost"));

            Conflicts.remove(level, camp, Chronicle.COMMAND);
            Territories.removeFaction(server, faction);
        });
    }

    @Test
    void aNewCampClaimsItsOwnCellOnTheFirstPass(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            Faction faction = Territories.createFaction(server, "fresh_camp", "Fresh Camp", Chronicle.COMMAND);
            TerritoryData data = TerritoryData.get(level);
            Anchor camp = Conflicts.found(level, new BlockPos(-30000, 64, 30000), "Fresh Camp", faction, AnchorTier.CAMP, false, Chronicle.COMMAND);
            Simulation.runPass(level);
            assertEquals(faction.index(), data.cellAt(camp.pos()).controller());
            Conflicts.remove(level, camp, Chronicle.COMMAND);
            Territories.removeFaction(server, faction);
        });
    }
}
