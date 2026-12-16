package com.example.worldwright.anchor;

import com.example.worldwright.ModBlocks;
import com.example.worldwright.TestWorld;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.faction.Pledges;
import com.example.worldwright.territory.TerritoryData;
import com.example.worldwright.territory.Territories;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(EphemeralTestServerProvider.class)
class AnchorCoresTest {

    private static FakePlayer player(ServerLevel level, String name) {
        return FakePlayerFactory.get(level, new GameProfile(UUID.nameUUIDFromBytes(name.getBytes()), name));
    }

    @Test
    void siegesFillUpPauseAndStartOver() {
        Sieges.Siege siege = new Sieges.Siege();
        assertFalse(siege.advance("north", false, 20, 60));
        assertFalse(siege.advance("north", false, 20, 60));
        assertEquals(40, siege.ticks());
        assertFalse(siege.advance("north", true, 20, 60), "a defender pauses it");
        assertEquals(40, siege.ticks());
        assertFalse(siege.advance("bandits", false, 20, 60), "another attacker starts over");
        assertEquals(20, siege.ticks());
        assertFalse(siege.advance(null, false, 20, 60), "everyone left");
        assertEquals(0, siege.ticks());
        assertFalse(siege.advance("north", false, 20, 60));
        assertFalse(siege.advance("north", false, 20, 60));
        assertTrue(siege.advance("north", false, 20, 60));
    }

    @Test
    void placeRazeReclaimAndTakeDown(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            FactionRegistry registry = FactionRegistry.get(server);
            Faction ashen = Territories.createFaction(server, "core_ashen", "Ashen", Chronicle.COMMAND);
            Faction north = Territories.createFaction(server, "core_north", "North", Chronicle.COMMAND);
            registry.setEnemies(ashen, north, true);
            FakePlayer builder = player(level, "builder");
            FakePlayer raider = player(level, "raider");
            FakePlayer drifter = player(level, "drifter");
            Pledges.set(builder, ashen);
            Pledges.set(raider, north);
            Pledges.set(drifter, null);

            BlockPos pos = new BlockPos(30000, 70, 30000);
            level.getChunk(pos);
            level.setBlockAndUpdate(pos, ModBlocks.CORES.get(AnchorTier.OUTPOST).get().defaultBlockState());
            ItemStack named = new ItemStack(ModBlocks.CORE_ITEMS.get(AnchorTier.OUTPOST).get());
            named.set(DataComponents.CUSTOM_NAME, Component.literal("Ember Keep"));

            assertTrue(AnchorCores.found(level, pos, drifter, AnchorTier.OUTPOST, named).contains("Pledge"));
            assertNull(AnchorCores.found(level, pos, builder, AnchorTier.OUTPOST, named));
            TerritoryData data = TerritoryData.get(level);
            Anchor anchor = data.anchorAt(pos);
            assertEquals("Ember Keep", anchor.name(), "a renamed core names the anchor");
            assertEquals("core_ashen", anchor.owner());
            assertTrue(anchor.hasCore());
            assertEquals(AnchorTier.OUTPOST, anchor.tier());

            assertTrue(AnchorCores.broken(level, pos, raider), "an enemy razes it");
            assertEquals(AnchorState.RUINED, anchor.state());
            assertNull(anchor.owner());
            assertTrue(level.getBlockState(pos).is(ModBlocks.RUINED_CORE.get()), "and leaves a ruined core");

            ItemStack cores = new ItemStack(ModBlocks.CORE_ITEMS.get(AnchorTier.CAMP).get(), 2);
            assertFalse(AnchorCores.reclaim(level, pos, drifter, cores).success());
            AnchorCores.Reclaim reclaimed = AnchorCores.reclaim(level, pos, raider, cores);
            assertTrue(reclaimed.success(), reclaimed.message().getString());
            assertEquals(1, cores.getCount(), "a core is used up");
            assertEquals("core_north", anchor.owner());
            assertEquals(AnchorState.CAPTURED, anchor.state());
            assertTrue(level.getBlockState(pos).is(ModBlocks.CORES.get(AnchorTier.OUTPOST).get()), "rebuilt at its old tier");

            assertFalse(AnchorCores.broken(level, pos, raider), "its own faction takes it down and keeps the block");
            assertNull(data.anchorAt(pos));
            assertEquals(java.util.List.of("found", "raze", "reclaim", "anchor_removed"),
                    Chronicle.read(level).stream().filter(e -> "ember_keep".equals(Chronicle.string(e, "anchor")))
                            .map(e -> Chronicle.string(e, "type")).toList());

            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            Territories.removeFaction(server, ashen);
            Territories.removeFaction(server, north);
        });
    }

    @Test
    void aCoreThatVanishesLeavesARuin(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            Faction faction = Territories.createFaction(server, "core_gone", "Gone", Chronicle.COMMAND);
            FakePlayer builder = player(level, "builder2");
            Pledges.set(builder, faction);
            BlockPos pos = new BlockPos(-30000, 70, 30000);
            level.getChunk(pos);
            level.setBlockAndUpdate(pos, ModBlocks.CORES.get(AnchorTier.CAMP).get().defaultBlockState());
            assertNull(AnchorCores.found(level, pos, builder, AnchorTier.CAMP, ItemStack.EMPTY));
            Anchor anchor = TerritoryData.get(level).anchorAt(pos);
            assertTrue(anchor.name().startsWith("Camp in the "), anchor.name());

            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());

            assertEquals(AnchorState.RUINED, anchor.state());
            assertTrue(faction.isFallen());
            assertTrue(Chronicle.read(level).stream().anyMatch(e -> anchor.id().equals(Chronicle.string(e, "anchor"))
                    && "raze".equals(Chronicle.string(e, "type")) && AnchorCores.DESTROYED.equals(Chronicle.string(e, "cause"))));

            Conflicts.remove(level, anchor, Chronicle.COMMAND);
            Territories.removeFaction(server, faction);
        });
    }

    @Test
    void recipesAndLootTablesLoad(MinecraftServer server) {
        TestWorld.run(server, () -> {
            for (AnchorTier tier : AnchorTier.values()) {
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath("worldwright", tier.id() + "_core");
                assertTrue(server.getRecipeManager().byKey(id).isPresent(), "recipe " + id);
                LootTable table = server.reloadableRegistries().getLootTable(ResourceKey.create(Registries.LOOT_TABLE,
                        id.withPrefix("blocks/")));
                assertNotSame(LootTable.EMPTY, table, "loot table " + id);
            }
        });
    }
}
