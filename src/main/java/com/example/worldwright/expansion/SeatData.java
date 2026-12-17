package com.example.worldwright.expansion;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.Map;

/**
 * Which factions have had their seat, kept in the Overworld's data. A faction is done once it got a seat, or already
 * held land when seats came to its world, or was told not to have one. A faction that loses its seat doesn't get
 * another: it is fallen, like any faction without anchors.
 */
public final class SeatData extends SavedData {
    public static final String FILE = "worldwright_seats";

    /** Set once the factions a world already had were looked at, the first time seats ran in it. */
    private boolean started;
    /** Faction id to the id of its seat anchor, or "" for a faction that needs none. */
    private final Map<String, String> done = new HashMap<>();
    /** Faction id to the game tick a seat was last looked for and no place was found. */
    private final Map<String, Long> lastTry = new HashMap<>();

    public static SeatData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new Factory<>(SeatData::new, SeatData::load), FILE);
    }

    public boolean started() { return started; }

    public void setStarted() {
        started = true;
        setDirty();
    }

    public boolean done(String faction) { return done.containsKey(faction); }

    /** The id of the faction's seat anchor, or null if it didn't get one here. */
    public String seat(String faction) {
        String id = done.get(faction);
        return id == null || id.isEmpty() ? null : id;
    }

    /** {@code anchor} is the seat's id, or "" for a faction that needs none. */
    public void setDone(String faction, String anchor) {
        done.put(faction, anchor);
        lastTry.remove(faction);
        setDirty();
    }

    /** A removed faction is forgotten, so one made later with the same id gets a seat. */
    public void forget(String faction) {
        if (done.remove(faction) != null | lastTry.remove(faction) != null) setDirty();
    }

    public long lastTry(String faction) { return lastTry.getOrDefault(faction, -1L); }

    public void setLastTry(String faction, long tick) {
        lastTry.put(faction, tick);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putBoolean("started", started);
        CompoundTag seats = new CompoundTag();
        done.forEach(seats::putString);
        tag.put("seats", seats);
        CompoundTag tries = new CompoundTag();
        lastTry.forEach(tries::putLong);
        tag.put("last_try", tries);
        return tag;
    }

    static SeatData load(CompoundTag tag, HolderLookup.Provider registries) {
        SeatData data = new SeatData();
        data.started = tag.getBoolean("started");
        CompoundTag seats = tag.getCompound("seats");
        for (String faction : seats.getAllKeys()) data.done.put(faction, seats.getString(faction));
        CompoundTag tries = tag.getCompound("last_try");
        for (String faction : tries.getAllKeys()) data.lastTry.put(faction, tries.getLong(faction));
        return data;
    }
}
