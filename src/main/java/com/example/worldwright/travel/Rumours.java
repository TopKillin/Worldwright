package com.example.worldwright.travel;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.HashMap;
import java.util.Map;

/**
 * What a player has heard from travelers, saved with them, also after dying.
 *
 * @param heard     when they last heard about each anchor, by "dimension|anchor id"
 * @param nextVisit the game tick a traveler may next come by, or 0 before the first is planned
 */
public record Rumours(Map<String, Long> heard, long nextVisit) {
    public static final Rumours NONE = new Rumours(Map.of(), 0);

    public static final Codec<Rumours> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("heard", Map.of()).forGetter(Rumours::heard),
            Codec.LONG.optionalFieldOf("next_visit", 0L).forGetter(Rumours::nextVisit)
    ).apply(instance, Rumours::new));

    public static String key(String dimension, String anchor) {
        return dimension + "|" + anchor;
    }

    /** When the player heard about this anchor, or -1 if never. */
    public long heardAt(String dimension, String anchor) {
        return heard.getOrDefault(key(dimension, anchor), -1L);
    }

    public Rumours hear(String dimension, String anchor, long tick) {
        Map<String, Long> copy = new HashMap<>(heard);
        copy.put(key(dimension, anchor), tick);
        return new Rumours(Map.copyOf(copy), nextVisit);
    }

    public Rumours withNextVisit(long tick) {
        return new Rumours(heard, tick);
    }
}
