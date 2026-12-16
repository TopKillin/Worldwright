package com.example.worldwright.territory;

import com.example.worldwright.TestWorld;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.network.CellsPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(EphemeralTestServerProvider.class)
class BordersTest {
    private static final int N = CellsPayload.SIZE;

    /** A grid where the given cells belong to faction 0 (red) and the rest is nobody's. */
    private static CellsPayload grid(int[][] owned) {
        int[] owners = new int[N * N], colors = new int[N * N];
        Arrays.fill(owners, CellsPayload.NOBODY);
        for (int[] c : owned) {
            owners[c[1] * N + c[0]] = 0;
            colors[c[1] * N + c[0]] = 0xFF0000;
        }
        return new CellsPayload(0, 0, 64, owners, colors);
    }

    @Test
    void oneClaimedCellHasFourEdges() {
        List<Borders.Edge> edges = Borders.edges(grid(new int[][]{{4, 4}}));
        assertEquals(4, edges.size());
        assertTrue(edges.stream().allMatch(e -> e.gx() == 4 && e.gz() == 4 && e.color() == 0xFF0000));
    }

    @Test
    void cellsOfOneOwnerShareNoEdge() {
        // Two cells side by side: 6 outer sides, none between them.
        List<Borders.Edge> edges = Borders.edges(grid(new int[][]{{4, 4}, {5, 4}}));
        assertEquals(6, edges.size());
        assertFalse(edges.stream().anyMatch(e -> e.gx() == 4 && e.side() == Borders.Side.EAST));
        assertFalse(edges.stream().anyMatch(e -> e.gx() == 5 && e.side() == Borders.Side.WEST));
    }

    @Test
    void theGridEdgeIsLeftOut() {
        // A corner cell: only its inner two sides are known.
        assertEquals(2, Borders.edges(grid(new int[][]{{0, 0}})).size());
        assertTrue(Borders.edges(CellsPayload.off()).isEmpty());
    }

    @Test
    void payloadsSurviveTheTrip() {
        CellsPayload sent = grid(new int[][]{{1, 2}, {3, 3}});
        sent.owners()[0] = CellsPayload.CONTESTED;
        sent.colors()[0] = CellsPayload.CONTESTED_COLOR;
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        CellsPayload.CODEC.encode(buf, sent);
        CellsPayload back = CellsPayload.CODEC.decode(buf);
        assertArrayEquals(sent.owners(), back.owners());
        assertArrayEquals(sent.colors(), back.colors());
        assertEquals(64, back.cellBlocks());

        buf = new FriendlyByteBuf(Unpooled.buffer());
        CellsPayload.CODEC.encode(buf, CellsPayload.off());
        assertTrue(CellsPayload.CODEC.decode(buf).isOff());
    }

    @Test
    void titlesAndSnapshotsFromRealCells(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            FactionRegistry registry = FactionRegistry.get(server);
            Faction red = Territories.createFaction(server, "border_red", "Red Band", Chronicle.COMMAND);
            Faction blue = Territories.createFaction(server, "border_blue", "Blue Band", Chronicle.COMMAND);
            TerritoryData data = TerritoryData.get(level);
            long owned = CellPos.pack(900, 900), contested = CellPos.pack(901, 900), empty = CellPos.pack(902, 900);
            data.setInfluence(owned, red.index(), 60);
            data.setControl(owned, red.index(), false);
            data.setInfluence(contested, red.index(), 30);
            data.setInfluence(contested, blue.index(), 40);
            data.setControl(contested, blue.index(), true);

            assertEquals("Red Band", Borders.title(data.cell(owned), registry).getString());
            assertEquals("Contested: Blue Band vs Red Band", Borders.title(data.cell(contested), registry).getString());
            assertEquals("Wilderness", Borders.title(data.cell(empty), registry).getString());

            CellsPayload cells = Borders.around(data, registry, owned);
            int middle = CellsPayload.REACH;
            assertEquals(red.index(), cells.owner(middle, middle));
            assertEquals(red.color(), cells.color(middle, middle));
            assertEquals(CellsPayload.CONTESTED, cells.owner(middle + 1, middle), "east of it");
            assertEquals(CellsPayload.NOBODY, cells.owner(middle + 2, middle));

            Territories.removeFaction(server, red, Chronicle.COMMAND);
            Territories.removeFaction(server, blue, Chronicle.COMMAND);
            assertEquals(CellsPayload.NOBODY, Borders.around(data, registry, owned).owner(middle, middle),
                    "a removed faction's land shows as nobody's");
        });
    }
}
