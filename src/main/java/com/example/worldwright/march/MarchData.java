package com.example.worldwright.march;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The marches out in one dimension, saved with it. */
public final class MarchData extends SavedData {
    public static final String FILE = "worldwright_marches";

    private final List<March> marches = new ArrayList<>();
    private int nextId = 1;

    public static MarchData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new Factory<>(MarchData::new, MarchData::load), FILE);
    }

    public List<March> all() { return List.copyOf(marches); }

    public List<March> of(String faction) {
        return marches.stream().filter(march -> march.faction.equals(faction)).toList();
    }

    /** The march whose members carry this tag now, or null. */
    @Nullable
    public March byTag(String tag) {
        for (March march : marches) if (tag.equals(march.tag)) return march;
        return null;
    }

    /** The factions whose leader is out on a march. */
    public Set<String> leadersAway() {
        Set<String> away = new HashSet<>();
        for (March march : marches) if (march.hasLeader()) away.add(march.faction);
        return away;
    }

    String newId() {
        setDirty();
        return "march_" + nextId++;
    }

    void add(March march) {
        marches.add(march);
        setDirty();
    }

    void remove(March march) {
        if (marches.remove(march)) setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("next_id", nextId);
        ListTag list = new ListTag();
        for (March march : marches) list.add(march.save());
        tag.put("marches", list);
        return tag;
    }

    static MarchData load(CompoundTag tag, HolderLookup.Provider registries) {
        MarchData data = new MarchData();
        data.nextId = Math.max(1, tag.getInt("next_id"));
        for (Tag element : tag.getList("marches", Tag.TAG_COMPOUND)) {
            March march = March.load((CompoundTag) element);
            if (march != null) data.marches.add(march);
        }
        return data;
    }
}
