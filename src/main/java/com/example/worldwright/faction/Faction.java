package com.example.worldwright.faction;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * A group that can hold land. Only the registry creates and removes them.
 *
 * Cells remember factions by their small {@link #index()} instead of their id, to stay small.
 * The index stays the same for as long as the faction exists.
 */
public final class Faction {
    /** Who owns the faction's identity. Imported factions keep living in their own mod's files. */
    public enum Source {
        WORLDWRIGHT, MOBWRIGHT;

        public String id() { return name().toLowerCase(Locale.ROOT); }

        static Source byId(String id) {
            for (Source source : values()) if (source.id().equals(id)) return source;
            return WORLDWRIGHT;
        }
    }

    /** Never fallen. */
    public static final long NOT_FALLEN = -1;

    private final String id;
    private final int index;
    private String name;
    private int color;
    private final Set<String> enemies = new LinkedHashSet<>();
    private Source source = Source.WORLDWRIGHT;
    private long fallenSince = NOT_FALLEN;

    Faction(String id, int index, String name, int color) {
        this.id = id;
        this.index = index;
        this.name = name;
        this.color = color;
    }

    public String id() { return id; }
    public int index() { return index; }
    public String name() { return name; }
    /** 0xRRGGBB. */
    public int color() { return color; }
    public Set<String> enemies() { return Collections.unmodifiableSet(enemies); }
    public Source source() { return source; }

    /** The game tick it lost its last anchor, or {@link #NOT_FALLEN}. */
    public long fallenSince() { return fallenSince; }
    public boolean isFallen() { return fallenSince != NOT_FALLEN; }

    public boolean isEnemyOf(Faction other) {
        return enemies.contains(other.id) || other.enemies.contains(id);
    }

    /** The name in the faction's color, for chat. */
    public MutableComponent displayName() {
        return Component.literal(name).withStyle(Style.EMPTY.withColor(color));
    }

    // Changes go through the registry, which marks the save as changed.
    void setName(String name) { this.name = name; }
    void setColor(int color) { this.color = color; }
    void setSource(Source source) { this.source = source; }
    void setFallenSince(long tick) { this.fallenSince = tick; }
    boolean addEnemy(String other) { return enemies.add(other); }
    boolean removeEnemy(String other) { return enemies.remove(other); }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", id);
        tag.putInt("index", index);
        tag.putString("name", name);
        tag.putInt("color", color);
        ListTag list = new ListTag();
        for (String enemy : enemies) list.add(StringTag.valueOf(enemy));
        tag.put("enemies", list);
        tag.putString("source", source.id());
        if (isFallen()) tag.putLong("fallen_since", fallenSince);
        return tag;
    }

    static Faction load(CompoundTag tag) {
        Faction faction = new Faction(tag.getString("id"), tag.getInt("index"), tag.getString("name"), tag.getInt("color"));
        for (Tag enemy : tag.getList("enemies", Tag.TAG_STRING)) faction.enemies.add(enemy.getAsString());
        faction.source = Source.byId(tag.getString("source"));
        if (tag.contains("fallen_since")) faction.fallenSince = tag.getLong("fallen_since");
        return faction;
    }
}
