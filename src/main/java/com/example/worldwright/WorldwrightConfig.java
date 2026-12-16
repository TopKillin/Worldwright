package com.example.worldwright;

import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;

/** worldwright-server.toml, kept in each world's serverconfig folder. */
public final class WorldwrightConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.IntValue PASS_INTERVAL;
    public static final ModConfigSpec.DoubleValue DECAY_PER_PASS;
    public static final ModConfigSpec.DoubleValue CLAIM_THRESHOLD;
    public static final ModConfigSpec.DoubleValue MARGIN;
    public static final ModConfigSpec.DoubleValue LOSE_THRESHOLD;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> DIMENSIONS;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.push("influence");
        PASS_INTERVAL = builder
                .comment("Ticks between influence passes. 1200 = one real minute.")
                .defineInRange("pass_interval", 1200, 20, 72000);
        DECAY_PER_PASS = builder
                .comment("Influence every faction loses in every cell, each pass. Anchors keep their own area topped up.")
                .defineInRange("decay_per_pass", 0.5, 0, 100);
        CLAIM_THRESHOLD = builder
                .comment("Influence a faction needs to take a cell.")
                .defineInRange("claim_threshold", 25.0, 0, 100);
        MARGIN = builder
                .comment("How far the leader must be ahead of the next faction to own a cell. Closer than this, the cell is contested.")
                .defineInRange("margin", 15.0, 0, 100);
        LOSE_THRESHOLD = builder
                .comment("An owner keeps its cell until its influence drops below this. Lower than claim_threshold, so borders don't flicker.")
                .defineInRange("lose_threshold", 20.0, 0, 100);
        DIMENSIONS = builder
                .comment("Dimensions where territory is simulated.")
                .defineListAllowEmpty("dimensions", List.of("minecraft:overworld"), () -> "minecraft:overworld",
                        value -> value instanceof String);
        builder.pop();
        SPEC = builder.build();
    }

    private WorldwrightConfig() {}
}
