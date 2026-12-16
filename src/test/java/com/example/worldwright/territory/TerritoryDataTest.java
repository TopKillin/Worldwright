package com.example.worldwright.territory;

import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import com.example.worldwright.TestWorld;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.common.IOUtilities;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(EphemeralTestServerProvider.class)
class TerritoryDataTest {

    @Test
    void cellPositionsFloorNegativeCoordinates() {
        assertEquals(CellPos.pack(0, 0), CellPos.of(new BlockPos(0, 64, 63), 4));
        assertEquals(CellPos.pack(1, 0), CellPos.of(new BlockPos(64, 64, 0), 4));
        assertEquals(CellPos.pack(-1, -1), CellPos.of(new BlockPos(-1, 64, -64), 4));
        assertEquals(CellPos.pack(-2, 0), CellPos.of(new BlockPos(-65, 64, 0), 4));
        long packed = CellPos.pack(-123456, 98765);
        assertEquals(-123456, CellPos.x(packed));
        assertEquals(98765, CellPos.z(packed));
    }

    @Test
    void cellsOnlyKeepFactionsAboveZero() {
        TerritoryData data = new TerritoryData();
        long pos = CellPos.pack(3, -2);
        data.setInfluence(pos, 0, 40);
        data.setInfluence(pos, 5, 150);
        assertEquals(40, data.cell(pos).influence(0));
        assertEquals(100, data.cell(pos).influence(5), "capped at 100");
        assertTrue(data.changedCells().contains(pos));

        data.setInfluence(pos, 0, 0);
        data.setInfluence(pos, 5, -3);
        assertNull(data.cell(pos), "an empty cell is dropped");
    }

    @Test
    void anchorIdsComeFromNamesAndStayUnique() {
        TerritoryData data = new TerritoryData();
        Anchor fort = data.addAnchor(new BlockPos(10, 64, 10), "Fort Ashfall", "ashen", AnchorTier.FORTRESS, 10, false);
        Anchor again = data.addAnchor(new BlockPos(20, 64, 10), "Fort Ashfall!", "ashen", AnchorTier.CAMP, 10, false);
        assertEquals("fort_ashfall", fort.id());
        assertEquals("fort_ashfall_2", again.id());
        assertNull(data.addAnchor(new BlockPos(10, 64, 10), "Same Spot", "ashen", AnchorTier.CAMP, 10, false));
        assertEquals(40, data.addAnchor(new BlockPos(0, 64, 0), "Big Camp", "ashen", AnchorTier.CAMP, 99, false).strength(),
                "strength is capped by the tier");
        assertSame(again, data.nearestAnchor(new BlockPos(19, 64, 10), 64));
        assertNull(data.nearestAnchor(new BlockPos(500, 64, 500), 64));
    }

    @Test
    void survivesSavingAndLoading(MinecraftServer server) {
        TerritoryData data = new TerritoryData();
        long pos = CellPos.pack(-7, 12);
        data.setInfluence(pos, 2, 37.5f);
        data.setInfluence(pos, 0, 12.25f);
        data.setControl(pos, 2, true);
        Anchor fort = data.addAnchor(new BlockPos(-400, 70, 800), "Fort Ashfall", "ashen", AnchorTier.FORTRESS, 55, true);
        data.setState(fort, AnchorState.RAIDED, 48000);
        data.setCooldownUntil(fort, 60000);
        data.addAnchor(new BlockPos(1, 2, 3), "Old Ruin", null, AnchorTier.CAMP, 0, false);

        TerritoryData loaded = TerritoryData.load(data.save(new CompoundTag(), server.registryAccess()), server.registryAccess());

        assertEquals(TerritoryData.DEFAULT_CELL_CHUNKS, loaded.cellChunks());
        Cell cell = loaded.cell(pos);
        assertEquals(37.5f, cell.influence(2));
        assertEquals(12.25f, cell.influence(0));
        assertEquals(2, cell.controller());
        assertTrue(cell.contested());
        assertTrue(loaded.changedCells().isEmpty(), "changed cells are not saved");

        Anchor fort2 = loaded.anchor("fort_ashfall");
        assertEquals(new BlockPos(-400, 70, 800), fort2.pos());
        assertEquals("Fort Ashfall", fort2.name());
        assertEquals("ashen", fort2.owner());
        assertEquals(AnchorTier.FORTRESS, fort2.tier());
        assertEquals(55, fort2.strength());
        assertEquals(AnchorState.RAIDED, fort2.state());
        assertEquals(48000, fort2.stateUntil());
        assertEquals(60000, fort2.cooldownUntil());
        assertTrue(fort2.hasCore());
        assertSame(fort2, loaded.anchorAt(new BlockPos(-400, 70, 800)));
        assertNull(loaded.anchor("old_ruin").owner());
    }

    @Test
    void removingAFactionClearsItsLandAndRuinsItsAnchors(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            FactionRegistry registry = FactionRegistry.get(server);
            Faction doomed = registry.create("doomed", "Doomed");
            Faction other = registry.create("survivor", "Survivor");
            TerritoryData data = TerritoryData.get(level);
            long pos = CellPos.pack(50, 50);
            data.setInfluence(pos, doomed.index(), 80);
            data.setInfluence(pos, other.index(), 30);
            data.setControl(pos, doomed.index(), false);
            Anchor keep = data.addAnchor(new BlockPos(3200, 64, 3200), "Doomed Keep", "doomed", AnchorTier.VILLAGE, 50, false);

            assertEquals(1, Territories.removeFaction(server, doomed));

            assertNull(registry.get("doomed"));
            assertEquals(0, data.cell(pos).influence(doomed.index()));
            assertEquals(30, data.cell(pos).influence(other.index()));
            assertEquals(Cell.NOBODY, data.cell(pos).controller());
            assertNull(keep.owner());
            assertEquals(AnchorState.RUINED, keep.state());
            assertEquals(0, keep.strength());

            data.removeAnchor(keep);
            data.setInfluence(pos, other.index(), 0);
            Territories.removeFaction(server, other);
        });
    }

    /** Writes the real file the way the game does on save, then reads it back like a restart would. */
    @Test
    void isWrittenToTheWorldFolder(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            TerritoryData live = TerritoryData.get(level);
            Anchor anchor = live.addAnchor(new BlockPos(-5000, 64, -5000), "Restart Test", "nobody", AnchorTier.OUTPOST, 20, false);
            DimensionDataStorage storage = level.getDataStorage();
            storage.save();
            IOUtilities.waitUntilIOWorkerComplete(); // the game writes the file on another thread

            Path file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(TerritoryData.FILE + ".dat");
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            TerritoryData loaded = TerritoryData.load(root.getCompound("data"), server.registryAccess());
            assertEquals("Restart Test", loaded.anchor(anchor.id()).name());
            live.removeAnchor(anchor);
        });
    }
}
