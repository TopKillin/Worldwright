package com.example.worldwright.expansion;

import com.example.worldwright.anchor.AnchorTier;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.minecraft.ResourceLocationException;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * One faction's settings file, config/worldwright/factions/&lt;faction&gt;.json: the biomes it likes and avoids, and its
 * temper. Every key is optional.
 *
 * @param likes  biome ids or tags (written with #) that score higher
 * @param avoids  biome ids or tags that are used only when nothing else is left
 * @param expands false to keep the faction from founding, upgrading or reclaiming anchors by itself
 *                (for a faction that players run)
 * @param seat    false to found no seat for the faction
 * @param structures for each tier the faction builds its own way, the structure template (from a data pack) to build
 *                   instead of Worldwright's
 * @param dimensions the dimensions the faction lives in, its seat's first; empty for the Overworld only
 * @param followsPortals true to follow players through portals from its land, founding a camp near where they come out
 * @param marches false to keep the faction from sending groups out by itself; follows {@code expands} when not given
 */
public record FactionSettings(List<String> likes, List<String> avoids, Temper temper, boolean expands, boolean seat,
                              Map<AnchorTier, ResourceLocation> structures, List<ResourceKey<Level>> dimensions,
                              boolean followsPortals, boolean marches) {
    /** No biome in particular, steady, expanding and with a seat, in the Overworld. For a faction without a file. */
    public static final FactionSettings DEFAULT = new FactionSettings(List.of(), List.of(), Temper.STEADY, true, true, Map.of());

    public FactionSettings {
        dimensions = List.copyOf(dimensions);
    }

    public FactionSettings(List<String> likes, List<String> avoids, Temper temper) {
        this(likes, avoids, temper, true, true, Map.of());
    }

    public FactionSettings(List<String> likes, List<String> avoids, Temper temper, boolean expands) {
        this(likes, avoids, temper, expands, true, Map.of());
    }

    public FactionSettings(List<String> likes, List<String> avoids, Temper temper, boolean expands, boolean seat) {
        this(likes, avoids, temper, expands, seat, Map.of());
    }

    public FactionSettings(List<String> likes, List<String> avoids, Temper temper, boolean expands, boolean seat,
                           Map<AnchorTier, ResourceLocation> structures) {
        this(likes, avoids, temper, expands, seat, structures, List.of(), false, expands);
    }

    /** The same settings, living in these dimensions. */
    public FactionSettings withDimensions(List<ResourceKey<Level>> dimensions) {
        return new FactionSettings(likes, avoids, temper, expands, seat, structures, dimensions, followsPortals, marches);
    }

    /** The same settings, following players through portals or not. */
    public FactionSettings withFollowsPortals(boolean follows) {
        return new FactionSettings(likes, avoids, temper, expands, seat, structures, dimensions, follows, marches);
    }

    /** The dimensions the faction lives in, never empty: the Overworld when the file names none. */
    public List<ResourceKey<Level>> home() {
        return dimensions.isEmpty() ? List.of(Level.OVERWORLD) : dimensions;
    }

    /** Where the faction's seat goes: the first of its dimensions. */
    public ResourceKey<Level> seatDimension() {
        return home().get(0);
    }

    /** Whether the faction founds, upgrades and reclaims anchors in this dimension by itself. */
    public boolean livesIn(ResourceKey<Level> dimension) {
        return home().contains(dimension);
    }

    public boolean likes(Holder<Biome> biome) { return matches(likes, biome); }
    public boolean avoids(Holder<Biome> biome) { return matches(avoids, biome); }

    private static boolean matches(List<String> entries, Holder<Biome> biome) {
        for (String entry : entries) {
            if (entry.startsWith("#")) {
                if (biome.is(TagKey.create(Registries.BIOME, ResourceLocation.parse(entry.substring(1))))) return true;
            } else if (biome.is(ResourceKey.create(Registries.BIOME, ResourceLocation.parse(entry)))) {
                return true;
            }
        }
        return false;
    }

    /** Reads a settings file. What's wrong goes into {@code problems}, and the rest is still used. */
    public static FactionSettings parse(String json, List<String> problems) {
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            problems.add("not valid JSON: " + e.getMessage());
            return DEFAULT;
        }
        if (!(root instanceof JsonObject object)) {
            problems.add("needs to be a JSON object");
            return DEFAULT;
        }
        List<String> likes = List.of(), avoids = List.of();
        if (object.has("biomes")) {
            if (object.get("biomes") instanceof JsonObject biomes) {
                likes = biomes(biomes, "likes", problems);
                avoids = biomes(biomes, "avoids", problems);
            } else {
                problems.add("\"biomes\" needs to be an object with \"likes\" and \"avoids\"");
            }
        }
        Temper temper = Temper.STEADY;
        if (object.has("temper")) {
            String id = object.get("temper").isJsonPrimitive() ? object.get("temper").getAsString() : "";
            temper = Temper.byId(id);
            if (temper == null) {
                problems.add("unknown temper \"" + id + "\" (aggressive, cautious or steady)");
                temper = Temper.STEADY;
            }
        }
        boolean expands = flag(object, "expands", problems);
        boolean seat = flag(object, "seat", problems);
        boolean follows = flag(object, "follows_portals", false, problems);
        return new FactionSettings(likes, avoids, temper, expands, seat, structures(object, problems), dimensions(object, problems), follows,
                flag(object, "marches", expands, problems));
    }

    /** "dimensions": ["minecraft:the_nether"]: where the faction lives. Missing or empty: the Overworld. */
    private static List<ResourceKey<Level>> dimensions(JsonObject object, List<String> problems) {
        if (!object.has("dimensions")) return List.of();
        if (!(object.get("dimensions") instanceof JsonArray array)) {
            problems.add("\"dimensions\" needs to be a list, such as [\"minecraft:the_nether\"]");
            return List.of();
        }
        List<ResourceKey<Level>> found = new ArrayList<>();
        for (JsonElement element : array) {
            String id = element.isJsonPrimitive() ? element.getAsString() : "";
            ResourceLocation location = id.isEmpty() ? null : ResourceLocation.tryParse(id);
            if (location == null) {
                problems.add("dimensions: \"" + id + "\" isn't a dimension id");
                continue;
            }
            ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, location);
            if (!found.contains(key)) found.add(key);
        }
        if (found.isEmpty() && !array.isEmpty()) problems.add("dimensions: none usable, so the Overworld");
        return found;
    }

    /** "structures": {"camp": "mypack:beast_camp"}: a structure template per tier. */
    private static Map<AnchorTier, ResourceLocation> structures(JsonObject object, List<String> problems) {
        if (!object.has("structures")) return Map.of();
        if (!(object.get("structures") instanceof JsonObject structures)) {
            problems.add("\"structures\" needs to be an object, such as {\"camp\": \"mypack:beast_camp\"}");
            return Map.of();
        }
        Map<AnchorTier, ResourceLocation> found = new EnumMap<>(AnchorTier.class);
        for (Map.Entry<String, JsonElement> entry : structures.entrySet()) {
            AnchorTier tier = AnchorTier.byId(entry.getKey());
            if (tier == null) {
                problems.add("structures: no tier called \"" + entry.getKey() + "\" (camp, outpost, village, fortress or capital)");
                continue;
            }
            String id = entry.getValue().isJsonPrimitive() ? entry.getValue().getAsString() : "";
            ResourceLocation location = ResourceLocation.tryParse(id);
            if (id.isEmpty() || location == null) {
                problems.add("structures." + entry.getKey() + ": \"" + id + "\" isn't a structure id");
                continue;
            }
            found.put(tier, location);
        }
        return Map.copyOf(found);
    }

    /** A true-or-false key, true when it's missing or wrong. */
    private static boolean flag(JsonObject object, String key, List<String> problems) {
        return flag(object, key, true, problems);
    }

    /** A true-or-false key, {@code fallback} when it's missing or wrong. */
    private static boolean flag(JsonObject object, String key, boolean fallback, List<String> problems) {
        if (!object.has(key)) return fallback;
        JsonElement value = object.get(key);
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) return value.getAsBoolean();
        problems.add("\"" + key + "\" needs to be true or false");
        return fallback;
    }

    private static List<String> biomes(JsonObject biomes, String key, List<String> problems) {
        if (!biomes.has(key)) return List.of();
        if (!(biomes.get(key) instanceof JsonArray array)) {
            problems.add("biomes." + key + " needs to be a list");
            return List.of();
        }
        List<String> found = new ArrayList<>();
        for (JsonElement element : array) {
            String entry = element.isJsonPrimitive() ? element.getAsString() : "";
            try {
                ResourceLocation.parse(entry.startsWith("#") ? entry.substring(1) : entry);
                if (entry.isEmpty() || entry.equals("#")) throw new ResourceLocationException("empty");
                found.add(entry);
            } catch (ResourceLocationException e) {
                problems.add("biomes." + key + ": \"" + entry + "\" isn't a biome id or #tag");
            }
        }
        return List.copyOf(found);
    }
}
