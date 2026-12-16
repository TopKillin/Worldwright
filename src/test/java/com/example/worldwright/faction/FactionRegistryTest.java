package com.example.worldwright.faction;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import com.example.worldwright.TestWorld;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.common.IOUtilities;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(EphemeralTestServerProvider.class)
class FactionRegistryTest {

    @Test
    void createsFactionsWithUniqueIdsAndIndexes() {
        FactionRegistry registry = new FactionRegistry();
        Faction ashen = registry.create("ashen", "Ashen Empire");
        Faction north = registry.create("north", "Northern Alliance");
        assertNotNull(ashen);
        assertNotNull(north);
        assertNotEquals(ashen.index(), north.index());
        assertNotEquals(ashen.color(), north.color());
        assertNull(registry.create("ashen", "Again"), "ids are unique");
        assertNull(registry.create("Bad Id", "x"), "ids are lowercase words");
        assertSame(north, registry.byIndex(north.index()));
    }

    @Test
    void removingFreesTheIndexAndTheEnemyEntries() {
        FactionRegistry registry = new FactionRegistry();
        Faction ashen = registry.create("ashen", "Ashen Empire");
        Faction north = registry.create("north", "Northern Alliance");
        registry.setEnemies(ashen, north, true);
        assertTrue(ashen.isEnemyOf(north));

        registry.remove("north");
        assertNull(registry.get("north"));
        assertEquals(Set.of(), ashen.enemies());
        Faction bandits = registry.create("bandits", "Bandits");
        assertEquals(north.index(), bandits.index(), "the next faction takes the free index");
    }

    @Test
    void survivesSavingAndLoading(MinecraftServer server) {
        FactionRegistry registry = new FactionRegistry();
        Faction ashen = registry.create("ashen", "Ashen Empire");
        Faction north = registry.create("north", "Northern Alliance");
        registry.setEnemies(ashen, north, true);
        registry.setFallenSince(north, 1234);
        registry.setSource(north, Faction.Source.MOBWRIGHT);

        FactionRegistry loaded = FactionRegistry.load(registry.save(new CompoundTag(), server.registryAccess()), server.registryAccess());

        Faction ashen2 = loaded.get("ashen");
        Faction north2 = loaded.get("north");
        assertEquals("Ashen Empire", ashen2.name());
        assertEquals(ashen.index(), ashen2.index());
        assertEquals(ashen.color(), ashen2.color());
        assertEquals(Set.of("north"), ashen2.enemies());
        assertFalse(ashen2.isFallen());
        assertEquals(1234, north2.fallenSince());
        assertEquals(Faction.Source.MOBWRIGHT, north2.source());
        assertSame(north2, loaded.byIndex(north.index()));
    }

    /** Writes the real file the way the game does on save, then reads it back like a restart would. */
    @Test
    void isWrittenToTheWorldFolder(MinecraftServer server) {
        TestWorld.run(server, () -> {
            FactionRegistry live = FactionRegistry.get(server);
            live.create("restart_test", "Restart Test");
            server.overworld().getDataStorage().save();
            IOUtilities.waitUntilIOWorkerComplete(); // the game writes the file on another thread

            Path file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(FactionRegistry.FILE + ".dat");
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            FactionRegistry loaded = FactionRegistry.load(root.getCompound("data"), server.registryAccess());
            assertEquals("Restart Test", loaded.get("restart_test").name());
            live.remove("restart_test");
        });
    }
}
