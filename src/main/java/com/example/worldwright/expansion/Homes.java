package com.example.worldwright.expansion;

import com.example.worldwright.WorldwrightMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerSetSpawnEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Every player's home: their bed or respawn point. Kept so factions settle away from it even while the player is
 * offline. Updated when a player sets their spawn, and when they log in.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class Homes extends SavedData {
    public static final String FILE = "worldwright_homes";

    private final Map<UUID, GlobalPos> homes = new HashMap<>();

    public static Homes get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new Factory<>(Homes::new, Homes::load), FILE);
    }

    /** The homes in one dimension. */
    public List<BlockPos> in(ResourceKey<Level> dimension) {
        List<BlockPos> found = new ArrayList<>();
        for (GlobalPos home : homes.values()) if (home.dimension().equals(dimension)) found.add(home.pos());
        return found;
    }

    public void set(UUID player, @Nullable GlobalPos home) {
        GlobalPos old = home == null ? homes.remove(player) : homes.put(player, home);
        if (old == null ? home != null : !old.equals(home)) setDirty();
    }

    @SubscribeEvent
    static void spawnSet(PlayerSetSpawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        BlockPos pos = event.getNewSpawn();
        get(player.server).set(player.getUUID(), pos == null ? null : GlobalPos.of(event.getSpawnLevel(), pos));
    }

    @SubscribeEvent
    static void loggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        BlockPos pos = player.getRespawnPosition();
        get(player.server).set(player.getUUID(), pos == null ? null : GlobalPos.of(player.getRespawnDimension(), pos));
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag list = new CompoundTag();
        for (Map.Entry<UUID, GlobalPos> entry : homes.entrySet()) {
            CompoundTag home = new CompoundTag();
            home.putString("dimension", entry.getValue().dimension().location().toString());
            home.put("pos", NbtUtils.writeBlockPos(entry.getValue().pos()));
            list.put(entry.getKey().toString(), home);
        }
        tag.put("homes", list);
        return tag;
    }

    static Homes load(CompoundTag tag, HolderLookup.Provider registries) {
        Homes homes = new Homes();
        CompoundTag list = tag.getCompound("homes");
        for (String key : list.getAllKeys()) {
            CompoundTag home = list.getCompound(key);
            BlockPos pos = NbtUtils.readBlockPos(home, "pos").orElse(null);
            ResourceLocation dimension = ResourceLocation.tryParse(home.getString("dimension"));
            if (pos == null || dimension == null) continue;
            try {
                homes.homes.put(UUID.fromString(key), GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dimension), pos));
            } catch (IllegalArgumentException ignored) {
                // not a player id: skip it
            }
        }
        return homes;
    }
}
