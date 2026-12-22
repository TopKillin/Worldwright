package com.example.worldwright.structure;

import com.example.worldwright.TestWorld;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.expansion.ExpansionRules;
import com.example.worldwright.expansion.GeneratedLand;
import com.example.worldwright.expansion.Land;
import com.example.worldwright.expansion.Seats;
import com.example.worldwright.expansion.Sites;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.territory.Territories;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Ground under the Nether's roof and on the End's islands. */
@ExtendWith(EphemeralTestServerProvider.class)
class FloorsTest {
    @Test
    void theFloorNearestAHeightWithRoomAboveIt() {
        // y 0..20: solid 0..4, open 5..9, solid 10, open 11..12, solid 13..15, open 16..19, solid 20 (the roof).
        boolean[] solid = new boolean[21];
        for (int y : new int[]{0, 1, 2, 3, 4, 10, 13, 14, 15, 20}) solid[y] = true;
        int none = Floors.NONE;
        assertEquals(4, Floors.pick(y -> solid[y], y -> !solid[y], 0, 20, -1, 5, 4));
        assertEquals(15, Floors.pick(y -> solid[y], y -> !solid[y], 0, 20, -1, 14, 4));
        // Only two open blocks over 10: enough for headroom 2, not 4.
        assertEquals(10, Floors.pick(y -> solid[y], y -> !solid[y], 0, 20, -1, 10, 2));
        assertEquals(15, Floors.pick(y -> solid[y], y -> !solid[y], 0, 20, -1, 11, 4));
        // Nothing at or below the sea counts.
        assertEquals(15, Floors.pick(y -> solid[y], y -> !solid[y], 0, 20, 4, 0, 4));
        // Nothing above the sea at all.
        assertEquals(none, Floors.pick(y -> solid[y], y -> !solid[y], 0, 20, 15, 0, 4));
    }

    /** A Nether cave: netherrack from y 30 up to the roof with a room 6 high on a floor at y 69, 31 blocks across. */
    private static BlockPos cave(ServerLevel nether, BlockPos center) {
        for (int x = -16; x <= 16; x++) {
            for (int z = -16; z <= 16; z++) nether.getChunk(center.offset(x, 0, z));
        }
        for (int x = -15; x <= 15; x++) {
            for (int z = -15; z <= 15; z++) {
                for (int y = 30; y <= 122; y++) {
                    BlockState state = y >= 70 && y <= 75 ? Blocks.AIR.defaultBlockState() : Blocks.NETHERRACK.defaultBlockState();
                    nether.setBlock(new BlockPos(center.getX() + x, y, center.getZ() + z), state, 2);
                }
            }
        }
        return center.atY(69);
    }

    @Test
    void underTheNethersRoofTheGroundIsTheCaveFloor(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel nether = server.getLevel(Level.NETHER);
            assertNotNull(nether);
            assertTrue(Floors.hasCeiling(nether));
            assertEquals(32, Floors.seaLevel(nether), "the lava's, not the Overworld's 63");
            assertFalse(Floors.hasCeiling(server.overworld()));
            BlockPos floor = cave(nether, new BlockPos(41000, 0, 41000));
            int x = floor.getX(), z = floor.getZ();

            assertEquals(69, Floors.floor(nether, x, z, 64, Floors.HEADROOM));
            assertEquals(69, Floors.floor(nether, x, z, 90, Floors.HEADROOM), "the cave's is the only floor with room");

            Land land = new GeneratedLand(nether);
            assertEquals(70, land.surface(x, z));
            assertFalse(land.water(x, z));

            Ground.Column column = Ground.column(nether, x, z, 69);
            assertEquals(69, column.ground());
            assertFalse(column.built());

            // A village-sized ring (radius 8) fits in the cave, on its floor.
            BlockPos room = Structures.room(nether, floor.above(), 8);
            assertNotNull(room);
            assertEquals(70, room.getY());
        });
    }

    @Test
    void ungeneratedNetherGroundIsAboveTheLavaAndUnderTheRoof(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel nether = server.getLevel(Level.NETHER);
            Land land = new GeneratedLand(nether);
            int found = 0;
            for (int i = 0; i < 12; i++) {
                int x = 52000 + i * 97, z = -52000 - i * 61;
                assertFalse(nether.hasChunk(x >> 4, z >> 4));
                int surface = land.surface(x, z);
                if (land.water(x, z)) continue;
                found++;
                assertTrue(surface > Floors.seaLevel(nether) + 1 && surface <= 127, "between the lava and the roof: " + surface);
            }
            assertTrue(found > 0, "some of a dozen columns have a floor");
        });
    }

    /** Flat end stone everywhere: where seats and camps go is up to the clear middle alone. */
    private record Flat(Holder<Biome> biome) implements Land {
        @Override public Holder<Biome> biome(int x, int z) { return biome; }
        @Override public int surface(int x, int z) { return 60; }
        @Override public boolean water(int x, int z) { return false; }
    }

    @Test
    void nothingSettlesOnTheEndsMiddleIsland(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel end = server.getLevel(Level.END);
            assertNotNull(end);
            assertTrue(Sites.keptClear(end, new BlockPos(600, 60, -400)));
            assertFalse(Sites.keptClear(end, new BlockPos(1200, 60, 0)));
            assertFalse(Sites.keptClear(server.overworld(), new BlockPos(600, 60, -400)));

            assertEquals(BlockPos.ZERO.getX(), Seats.center(end).getX());
            Faction faction = Territories.createFaction(server, "floors_end", "floors_end", Chronicle.COMMAND);
            try {
                Land land = new Flat(end.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.END_HIGHLANDS));
                List<Seats.Site> sites = Seats.rank(end, faction, land);
                assertFalse(sites.isEmpty());
                for (Seats.Site site : sites) {
                    double out = Math.sqrt((double) site.pos().getX() * site.pos().getX() + (double) site.pos().getZ() * site.pos().getZ());
                    assertTrue(out >= Sites.END_CLEAR, "out among the outer islands: " + site.pos());
                    assertTrue(out <= Sites.END_CLEAR + ExpansionRules.DEFAULTS.seatRange() + 32, site.pos().toShortString());
                }
            } finally {
                Territories.removeFaction(server, faction);
            }
        });
    }
}
