package com.example.worldwright.faction;

import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Every faction in the world, shared by all dimensions. Saved with the Overworld.
 *
 * To remove a faction, use {@code Territories.removeFaction}: it also clears the faction's land first.
 */
public final class FactionRegistry extends SavedData {
    public static final String FILE = "worldwright_factions";
    /** Lowercase letters, digits and _, like the ids in Mobwright's files. */
    public static final Pattern ID = Pattern.compile("[a-z0-9_]{1,32}");

    /** New factions take the next of these, so neighbors are easy to tell apart on the map. */
    private static final ChatFormatting[] PALETTE = {
            ChatFormatting.RED, ChatFormatting.BLUE, ChatFormatting.GREEN, ChatFormatting.GOLD,
            ChatFormatting.DARK_PURPLE, ChatFormatting.AQUA, ChatFormatting.YELLOW, ChatFormatting.DARK_GREEN,
            ChatFormatting.LIGHT_PURPLE, ChatFormatting.DARK_AQUA, ChatFormatting.DARK_RED, ChatFormatting.DARK_BLUE};

    private final Map<String, Faction> byId = new LinkedHashMap<>();
    /** Position = the faction's index. Removed factions leave a null that the next new faction fills. */
    private final List<Faction> byIndex = new ArrayList<>();

    public static FactionRegistry get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new Factory<>(FactionRegistry::new, FactionRegistry::load), FILE);
    }

    public Collection<Faction> all() { return Collections.unmodifiableCollection(byId.values()); }

    @Nullable
    public Faction get(String id) { return byId.get(id); }

    @Nullable
    public Faction byIndex(int index) {
        return index >= 0 && index < byIndex.size() ? byIndex.get(index) : null;
    }

    /** Null if the id is taken or not a valid id. */
    @Nullable
    public Faction create(String id, String name) {
        if (!ID.matcher(id).matches() || byId.containsKey(id)) return null;
        int index = byIndex.indexOf(null);
        if (index < 0) {
            index = byIndex.size();
            byIndex.add(null);
        }
        Faction faction = new Faction(id, index, name, PALETTE[byId.size() % PALETTE.length].getColor());
        byIndex.set(index, faction);
        byId.put(id, faction);
        setDirty();
        return faction;
    }

    /** Only takes it out of the registry. Other factions stop listing it as an enemy. */
    @Nullable
    public Faction remove(String id) {
        Faction faction = byId.remove(id);
        if (faction == null) return null;
        byIndex.set(faction.index(), null);
        for (Faction other : byId.values()) other.removeEnemy(id);
        setDirty();
        return faction;
    }

    public void rename(Faction faction, String name) {
        faction.setName(name);
        setDirty();
    }

    public void setColor(Faction faction, int color) {
        faction.setColor(color);
        setDirty();
    }

    public void setSource(Faction faction, Faction.Source source) {
        faction.setSource(source);
        setDirty();
    }

    /** Both sides list each other, so it reads the same from either one. */
    public void setEnemies(Faction one, Faction other, boolean enemies) {
        if (one == other) return;
        if (enemies) {
            one.addEnemy(other.id());
            other.addEnemy(one.id());
        } else {
            one.removeEnemy(other.id());
            other.removeEnemy(one.id());
        }
        setDirty();
    }

    /** {@link Faction#NOT_FALLEN} to bring it back. */
    public void setFallenSince(Faction faction, long tick) {
        if (faction.fallenSince() == tick) return;
        faction.setFallenSince(tick);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Faction faction : byId.values()) list.add(faction.save());
        tag.put("factions", list);
        return tag;
    }

    static FactionRegistry load(CompoundTag tag, HolderLookup.Provider registries) {
        FactionRegistry registry = new FactionRegistry();
        for (Tag entry : tag.getList("factions", Tag.TAG_COMPOUND)) {
            Faction faction = Faction.load((CompoundTag) entry);
            if (!ID.matcher(faction.id()).matches() || registry.byId.containsKey(faction.id())) continue;
            while (registry.byIndex.size() <= faction.index()) registry.byIndex.add(null);
            if (registry.byIndex.get(faction.index()) != null) continue;
            registry.byIndex.set(faction.index(), faction);
            registry.byId.put(faction.id(), faction);
        }
        return registry;
    }
}
