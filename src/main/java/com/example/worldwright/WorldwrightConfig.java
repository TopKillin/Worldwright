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

    public static final ModConfigSpec.DoubleValue RAID_STRENGTH_LOSS;
    public static final ModConfigSpec.DoubleValue RAID_DAYS;
    public static final ModConfigSpec.DoubleValue CAPTURE_GRACE_DAYS;
    public static final ModConfigSpec.DoubleValue CAPTURE_COOLDOWN_DAYS;
    public static final ModConfigSpec.DoubleValue RECLAIM_STRENGTH;
    public static final ModConfigSpec.DoubleValue FOUND_STRENGTH;
    public static final ModConfigSpec.BooleanValue CONTAINER_RAIDS;
    public static final ModConfigSpec.DoubleValue RAID_RADIUS;
    public static final ModConfigSpec.DoubleValue FALLEN_DAYS;
    public static final ModConfigSpec.IntValue CAPTURE_SECONDS;
    public static final ModConfigSpec.DoubleValue CAPTURE_RADIUS;
    public static final ModConfigSpec.BooleanValue PLAYERS_CAN_CAPTURE;
    public static final ModConfigSpec.BooleanValue BORDER_TITLES;
    public static final ModConfigSpec.BooleanValue IMPORT_MOBWRIGHT_FACTIONS;
    public static final ModConfigSpec.IntValue CAPTURE_REPUTATION;
    public static final ModConfigSpec.IntValue RAZE_REPUTATION;
    public static final ModConfigSpec.IntValue DEFEND_REPUTATION;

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

        builder.push("conflict");
        RAID_STRENGTH_LOSS = builder
                .comment("Strength a raided anchor loses.")
                .defineInRange("raid_strength_loss", 30.0, 0, 100);
        RAID_DAYS = builder
                .comment("In-game days a raided anchor projects at half strength before it recovers.")
                .defineInRange("raid_days", 1.0, 0, 365);
        CAPTURE_GRACE_DAYS = builder
                .comment("In-game days a captured anchor projects at a quarter of its strength while its new owner settles in.")
                .defineInRange("capture_grace_days", 3.0, 0, 365);
        CAPTURE_COOLDOWN_DAYS = builder
                .comment("In-game days before the same anchor can be captured again.")
                .defineInRange("capture_cooldown_days", 1.0, 0, 365);
        FOUND_STRENGTH = builder
                .comment("Strength a newly founded anchor starts with. 30 is enough to claim its own cell on the next pass.")
                .defineInRange("found_strength", 30.0, 0, 100);
        RECLAIM_STRENGTH = builder
                .comment("Strength a reclaimed ruin starts with.")
                .defineInRange("reclaim_strength", 10.0, 0, 100);
        FALLEN_DAYS = builder
                .comment("In-game days a faction with no anchors stays listed as fallen before it is removed. Factions from Mobwright are never removed.")
                .defineInRange("fallen_days", 30.0, 0, 3650);
        CAPTURE_SECONDS = builder
                .comment("Seconds attackers must hold the area around a core, with no defender in it, to capture the anchor.")
                .defineInRange("capture_seconds", 60, 1, 3600);
        CAPTURE_RADIUS = builder
                .comment("Blocks around a core that count as its area, for capturing and defending.")
                .defineInRange("capture_radius", 16.0, 1, 128);
        PLAYERS_CAN_CAPTURE = builder
                .comment("Whether players can capture anchors by holding their area.")
                .define("players_can_capture", true);
        CONTAINER_RAIDS = builder
                .comment("Whether an enemy of an anchor's owner raids it by taking items from a container near its core.")
                .define("container_raids", true);
        RAID_RADIUS = builder
                .comment("Blocks around a core where taking items from a container raids it.")
                .defineInRange("raid_radius", 16.0, 1, 128);
        builder.pop();

        builder.push("mobwright");
        IMPORT_MOBWRIGHT_FACTIONS = builder
                .comment("If Mobwright is installed: make its factions Worldwright factions, so they can hold land.")
                .define("import_factions", true);
        CAPTURE_REPUTATION = builder
                .comment("Reputation a player gains (negative: loses) with a Mobwright faction for capturing its anchor.")
                .defineInRange("capture_reputation", -20, -200, 200);
        RAZE_REPUTATION = builder
                .comment("The same for razing its anchor.")
                .defineInRange("raze_reputation", -30, -200, 200);
        DEFEND_REPUTATION = builder
                .comment("The same for being there when a siege of its anchor fails.")
                .defineInRange("defend_reputation", 5, -200, 200);
        builder.pop();

        builder.push("display");
        BORDER_TITLES = builder
                .comment("Show the owner's name as a title when a player walks into land with a different owner.")
                .define("border_titles", true);
        builder.pop();
        SPEC = builder.build();
    }

    private WorldwrightConfig() {}
}
