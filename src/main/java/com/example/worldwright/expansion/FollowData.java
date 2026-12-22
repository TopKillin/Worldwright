package com.example.worldwright.expansion;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The dimensions factions followed players into through portals, kept in the Overworld's data. A faction lives in a
 * dimension it followed into, as if its settings file named it, until it holds nothing there and has no lead left.
 */
public final class FollowData extends SavedData {
    public static final String FILE = "worldwright_follows";

    /**
     * Where a faction was led into a dimension.
     *
     * @param from the dimension the players left from, which pays for the first camp
     * @param pos  where they came out, or null once the first camp was founded
     */
    public record Lead(ResourceKey<Level> from, @Nullable BlockPos pos) {}

    /** Faction id to the dimensions it followed into. */
    private final Map<String, Map<ResourceKey<Level>, Lead>> follows = new LinkedHashMap<>();

    public static FollowData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new Factory<>(FollowData::new, FollowData::load), FILE);
    }

    /** Whether the faction followed players into this dimension. */
    public boolean follows(String faction, ResourceKey<Level> dimension) {
        Map<ResourceKey<Level>, Lead> leads = follows.get(faction);
        return leads != null && leads.containsKey(dimension);
    }

    @Nullable
    public Lead lead(String faction, ResourceKey<Level> dimension) {
        Map<ResourceKey<Level>, Lead> leads = follows.get(faction);
        return leads == null ? null : leads.get(dimension);
    }

    public void setLead(String faction, ResourceKey<Level> dimension, Lead lead) {
        follows.computeIfAbsent(faction, id -> new LinkedHashMap<>()).put(dimension, lead);
        setDirty();
    }

    /** The faction stops living in this dimension. */
    public void forget(String faction, ResourceKey<Level> dimension) {
        Map<ResourceKey<Level>, Lead> leads = follows.get(faction);
        if (leads == null || leads.remove(dimension) == null) return;
        if (leads.isEmpty()) follows.remove(faction);
        setDirty();
    }

    /** A removed faction is forgotten everywhere. */
    public void forget(String faction) {
        if (follows.remove(faction) != null) setDirty();
    }

    /** The dimensions some faction followed into. */
    public Set<ResourceKey<Level>> dimensions() {
        Set<ResourceKey<Level>> all = new HashSet<>();
        for (Map<ResourceKey<Level>, Lead> leads : follows.values()) all.addAll(leads.keySet());
        return all;
    }

    /** Every dimension each faction followed into. */
    public Map<ResourceKey<Level>, Lead> of(String faction) {
        return Map.copyOf(follows.getOrDefault(faction, Map.of()));
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag factions = new CompoundTag();
        follows.forEach((faction, leads) -> {
            ListTag list = new ListTag();
            leads.forEach((dimension, lead) -> {
                CompoundTag entry = new CompoundTag();
                entry.putString("dimension", dimension.location().toString());
                entry.putString("from", lead.from().location().toString());
                if (lead.pos() != null) entry.putLong("pos", lead.pos().asLong());
                list.add(entry);
            });
            factions.put(faction, list);
        });
        tag.put("factions", factions);
        return tag;
    }

    static FollowData load(CompoundTag tag, HolderLookup.Provider registries) {
        FollowData data = new FollowData();
        CompoundTag factions = tag.getCompound("factions");
        for (String faction : factions.getAllKeys()) {
            Map<ResourceKey<Level>, Lead> leads = new HashMap<>();
            for (Tag element : factions.getList(faction, Tag.TAG_COMPOUND)) {
                CompoundTag entry = (CompoundTag) element;
                ResourceKey<Level> dimension = dimension(entry.getString("dimension")), from = dimension(entry.getString("from"));
                if (dimension == null || from == null) continue;
                leads.put(dimension, new Lead(from, entry.contains("pos") ? BlockPos.of(entry.getLong("pos")) : null));
            }
            if (!leads.isEmpty()) data.follows.put(faction, new LinkedHashMap<>(leads));
        }
        return data;
    }

    @Nullable
    private static ResourceKey<Level> dimension(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? null : ResourceKey.create(Registries.DIMENSION, location);
    }
}
