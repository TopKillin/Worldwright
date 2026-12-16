package com.example.worldwright.anchor;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.Arrays;
import java.util.stream.Collectors;

/** Default names for anchors: "Outpost in the Taiga". */
public final class AnchorNames {
    private AnchorNames() {}

    public static String defaultName(ServerLevel level, BlockPos pos, AnchorTier tier) {
        return tier.displayName() + " in the " + biomeName(level, pos);
    }

    /** "Dark Forest", from the biome's id. */
    public static String biomeName(ServerLevel level, BlockPos pos) {
        return level.getBiome(pos).unwrapKey().map(key -> titleCase(key.location().getPath())).orElse("Wilds");
    }

    /** "dark_forest" → "Dark Forest". */
    public static String titleCase(String id) {
        return Arrays.stream(id.split("_")).filter(word -> !word.isEmpty())
                .map(word -> Character.toUpperCase(word.charAt(0)) + word.substring(1))
                .collect(Collectors.joining(" "));
    }
}
