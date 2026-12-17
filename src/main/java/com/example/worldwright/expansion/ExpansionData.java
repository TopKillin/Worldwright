package com.example.worldwright.expansion;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.Map;

/** What expansion remembers in one dimension: when the next turn is, and when each faction last lost an anchor. */
public final class ExpansionData extends SavedData {
    public static final String FILE = "worldwright_expansion";
    /** No turn planned yet. */
    public static final long NONE = -1;

    private long nextTurn = NONE;
    private final Map<String, Long> lastLoss = new HashMap<>();

    public static ExpansionData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new Factory<>(ExpansionData::new, ExpansionData::load), FILE);
    }

    /** The game tick of the next expansion turn, or {@link #NONE}. */
    public long nextTurn() { return nextTurn; }

    public void setNextTurn(long tick) {
        if (nextTurn == tick) return;
        nextTurn = tick;
        setDirty();
    }

    /** The game tick the faction last lost an anchor here, or {@link #NONE}. */
    public long lastLoss(String faction) { return lastLoss.getOrDefault(faction, NONE); }

    public void setLastLoss(String faction, long tick) {
        lastLoss.put(faction, tick);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong("next_turn", nextTurn);
        CompoundTag losses = new CompoundTag();
        lastLoss.forEach(losses::putLong);
        tag.put("last_loss", losses);
        return tag;
    }

    static ExpansionData load(CompoundTag tag, HolderLookup.Provider registries) {
        ExpansionData data = new ExpansionData();
        if (tag.contains("next_turn")) data.nextTurn = tag.getLong("next_turn");
        CompoundTag losses = tag.getCompound("last_loss");
        for (String faction : losses.getAllKeys()) data.lastLoss.put(faction, losses.getLong(faction));
        return data;
    }
}
