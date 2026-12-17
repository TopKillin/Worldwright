package com.example.worldwright.chronicle;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.territory.CellPos;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * The history log: one line of JSON per event, in {@code <world>/worldwright/chronicle/<dimension>.jsonl}.
 * Lines are only ever added, never changed. Faction events (created, fallen, removed) go in the Overworld's file.
 *
 * <pre>{"day":89,"tick":1782000,"type":"capture","anchor":"fort_ashfall","name":"Fort Ashfall","cell":[12,-4],
 * "faction":"north","from":"ashen","cause":"player:&lt;uuid&gt;"}</pre>
 */
public final class Chronicle {
    public static final String FOUND = "found", RAID = "raid", CAPTURE = "capture", RAZE = "raze", RECLAIM = "reclaim", UPGRADE = "upgrade",
            ANCHOR_REMOVED = "anchor_removed", CELLS_GAINED = "cells_gained", CELLS_LOST = "cells_lost",
            FACTION_CREATED = "faction_created", FACTION_FALLEN = "faction_fallen", FACTION_RESTORED = "faction_restored",
            FACTION_REMOVED = "faction_removed";

    /** "cause" for things the simulation did by itself. */
    public static final String SIM = "sim";
    /** "cause" for commands run by the console or a command block. */
    public static final String COMMAND = "command";

    /** cells_gained and cells_lost list at most this many cells; "count" always has the full number. */
    private static final int MAX_CELLS_LISTED = 64;
    private static final Gson GSON = new Gson();

    private Chronicle() {}

    /** A new entry with the day and tick filled in. Add details, then {@link #write}. */
    public static Entry entry(ServerLevel level, String type) {
        long tick = level.getGameTime();
        Entry entry = new Entry();
        entry.json.addProperty("day", tick / 24000);
        entry.json.addProperty("tick", tick);
        entry.json.addProperty("type", type);
        return entry;
    }

    public static void write(ServerLevel level, Entry entry) {
        Path file = file(level);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(entry.json) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            WorldwrightMod.LOGGER.error("Could not write to the chronicle {}", file, e);
        }
    }

    /** Every entry of this dimension, oldest first. Broken lines are skipped. */
    public static List<JsonObject> read(ServerLevel level) {
        Path file = file(level);
        List<JsonObject> entries = new ArrayList<>();
        if (!Files.exists(file)) return entries;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                try {
                    JsonElement element = GSON.fromJson(line, JsonElement.class);
                    if (element != null && element.isJsonObject()) entries.add(element.getAsJsonObject());
                } catch (JsonParseException ignored) {
                    // A half-written line from a crash. The rest still counts.
                }
            }
        } catch (IOException e) {
            WorldwrightMod.LOGGER.error("Could not read the chronicle {}", file, e);
        }
        return entries;
    }

    public static Path file(ServerLevel level) {
        String dimension = level.dimension().location().toString().replace(':', '_').replace('/', '_');
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve("worldwright").resolve("chronicle").resolve(dimension + ".jsonl");
    }

    // ------------------------------------------------------------------ reading entries

    @Nullable
    public static String string(JsonObject entry, String key) {
        JsonElement value = entry.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    public static long number(JsonObject entry, String key) {
        JsonElement value = entry.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsLong() : 0;
    }

    /** True if the entry's cell, or one of its listed cells, is this one. */
    public static boolean touches(JsonObject entry, long cell) {
        if (matches(entry.get("cell"), cell)) return true;
        JsonElement cells = entry.get("cells");
        if (cells == null || !cells.isJsonArray()) return false;
        for (JsonElement each : cells.getAsJsonArray()) if (matches(each, cell)) return true;
        return false;
    }

    private static boolean matches(@Nullable JsonElement element, long cell) {
        if (element == null || !element.isJsonArray() || element.getAsJsonArray().size() != 2) return false;
        JsonArray pair = element.getAsJsonArray();
        try {
            return pair.get(0).getAsInt() == CellPos.x(cell) && pair.get(1).getAsInt() == CellPos.z(cell);
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ building entries

    public static final class Entry {
        private final JsonObject json = new JsonObject();

        private Entry() {}

        /** The anchor's id, name and cell. */
        public Entry anchor(Anchor anchor, long cell) {
            json.addProperty("anchor", anchor.id());
            json.addProperty("name", anchor.name());
            json.addProperty("tier", anchor.tier().id());
            return cell(cell);
        }

        public Entry cell(long cell) {
            json.add("cell", pair(cell));
            return this;
        }

        /** Who did it, or who it happened to. Skipped when null. */
        public Entry faction(@Nullable String faction) {
            if (faction != null) json.addProperty("faction", faction);
            return this;
        }

        /** Who lost something. Skipped when null. */
        public Entry from(@Nullable String faction) {
            if (faction != null) json.addProperty("from", faction);
            return this;
        }

        public Entry cause(String cause) {
            json.addProperty("cause", cause);
            return this;
        }

        public Entry number(String key, long value) {
            json.addProperty(key, value);
            return this;
        }

        public Entry cells(long[] cells) {
            json.addProperty("count", cells.length);
            JsonArray list = new JsonArray();
            for (int i = 0; i < Math.min(cells.length, MAX_CELLS_LISTED); i++) list.add(pair(cells[i]));
            json.add("cells", list);
            return this;
        }

        public JsonObject json() { return json; }

        private static JsonArray pair(long cell) {
            JsonArray pair = new JsonArray();
            pair.add(CellPos.x(cell));
            pair.add(CellPos.z(cell));
            return pair;
        }
    }
}
