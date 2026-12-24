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

    public static final ModConfigSpec.BooleanValue DIRECTOR;
    public static final ModConfigSpec.BooleanValue HOLD_BACK_MONSTERS;
    public static final ModConfigSpec.IntValue DIRECTOR_INTERVAL;
    public static final ModConfigSpec.IntValue MAX_SPAWNS_PER_PASS;
    public static final ModConfigSpec.DoubleValue DIRECTOR_RANGE;
    public static final ModConfigSpec.DoubleValue MIN_PLAYER_DISTANCE;
    public static final ModConfigSpec.DoubleValue GARRISON_PER_STRENGTH;
    public static final ModConfigSpec.IntValue MAX_GARRISON;
    public static final ModConfigSpec.DoubleValue PATROL_PER_STRENGTH;
    public static final ModConfigSpec.IntValue MAX_PATROL;
    public static final ModConfigSpec.BooleanValue DIRECTOR_RAIDS;
    public static final ModConfigSpec.DoubleValue RAID_RANGE;
    public static final ModConfigSpec.DoubleValue RAID_MIN_STRENGTH;
    public static final ModConfigSpec.IntValue RAID_PARTY_MAX;
    public static final ModConfigSpec.DoubleValue RAID_INTERVAL_DAYS;
    public static final ModConfigSpec.IntValue RUIN_COUNT;
    public static final ModConfigSpec.DoubleValue LEADER_RETURN_DAYS;

    public static final ModConfigSpec.DoubleValue ANCHOR_MIN_DISTANCE;
    public static final ModConfigSpec.DoubleValue SPAWN_DISTANCE;
    public static final ModConfigSpec.DoubleValue HOME_DISTANCE;
    public static final ModConfigSpec.IntValue MAX_SLOPE;
    public static final ModConfigSpec.BooleanValue EXPANSION;
    public static final ModConfigSpec.DoubleValue TURN_DAYS;
    public static final ModConfigSpec.DoubleValue KEEP_STRENGTH;
    public static final ModConfigSpec.DoubleValue POWER_PER_ANCHOR;
    public static final ModConfigSpec.DoubleValue FOUND_COST;
    public static final ModConfigSpec.DoubleValue RECLAIM_COST;
    public static final ModConfigSpec.DoubleValue RECLAIM_DISTANCE;
    public static final ModConfigSpec.DoubleValue UPGRADE_FULL_DAYS;
    public static final ModConfigSpec.DoubleValue UPGRADE_COST_OUTPOST;
    public static final ModConfigSpec.DoubleValue UPGRADE_COST_VILLAGE;
    public static final ModConfigSpec.DoubleValue UPGRADE_COST_FORTRESS;
    public static final ModConfigSpec.DoubleValue UPGRADE_COST_CAPITAL;
    public static final ModConfigSpec.DoubleValue WAR_DAYS;
    public static final ModConfigSpec.BooleanValue SEATS;
    public static final ModConfigSpec.DoubleValue SEAT_DISTANCE;
    public static final ModConfigSpec.DoubleValue SEAT_RANGE;
    public static final ModConfigSpec.DoubleValue SEAT_STRENGTH;
    public static final ModConfigSpec.BooleanValue TRAVELERS;
    public static final ModConfigSpec.ConfigValue<String> TRAVELER_NPC;
    public static final ModConfigSpec.DoubleValue TRAVELER_EVERY_DAYS;
    public static final ModConfigSpec.DoubleValue TRAVELER_STAY_MINUTES;
    public static final ModConfigSpec.IntValue TRAVELER_RUMOURS;
    public static final ModConfigSpec.DoubleValue TRAVELER_RANGE;
    public static final ModConfigSpec.DoubleValue TRAVELER_NEWS_DAYS;

    public static final ModConfigSpec.BooleanValue MARCHES;
    public static final ModConfigSpec.DoubleValue MARCH_ORDERS_MINUTES;
    public static final ModConfigSpec.IntValue MARCHES_PER_FACTION;
    public static final ModConfigSpec.DoubleValue MARCH_RANGE;
    public static final ModConfigSpec.DoubleValue MARCH_SPEED;
    public static final ModConfigSpec.BooleanValue UNSEEN_CAPTURES;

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

        builder.push("director");
        DIRECTOR = builder
                .comment("If Mobwright is installed: spawn each faction's own mobs and NPCs on its land, from its roster",
                        "(config/worldwright/rosters/<faction>.json, or every Mobwright mob and NPC of that faction).")
                .define("enabled", true);
        HOLD_BACK_MONSTERS = builder
                .comment("Keep hostile mobs from spawning by themselves in cells a faction owns and that aren't contested.",
                        "Covers the game's own spawns, and Mobwright's natural spawn rules when its version supports it.")
                .define("hold_back_monsters", true);
        DIRECTOR_INTERVAL = builder
                .comment("Ticks between director passes. 400 = 20 seconds.")
                .defineInRange("pass_interval", 400, 20, 72000);
        MAX_SPAWNS_PER_PASS = builder
                .comment("The most mobs and NPCs one pass brings in, over the whole server.")
                .defineInRange("max_spawns_per_pass", 8, 0, 200);
        DIRECTOR_RANGE = builder
                .comment("Blocks around each player where the director looks after anchors.")
                .defineInRange("range", 64.0, 16, 256);
        MIN_PLAYER_DISTANCE = builder
                .comment("Patrols and raiders appear at least this many blocks from every player.",
                        "Guards, residents and ruin mobs appear by their core, at least 10 blocks from every player.")
                .defineInRange("min_player_distance", 24.0, 10, 128);
        GARRISON_PER_STRENGTH = builder
                .comment("An anchor gets one guard point for every this much strength, times its level (camp 1 to capital 5).",
                        "A rank 1 guard costs 1 point, then 2, 4 and 8 for ranks 2 to 4.")
                .defineInRange("garrison_per_strength", 20.0, 1, 100);
        MAX_GARRISON = builder
                .comment("The most guards one anchor keeps, not counting the faction's leader at its seat.")
                .defineInRange("max_garrison", 8, 0, 50);
        PATROL_PER_STRENGTH = builder
                .comment("An anchor sends out one patrol for every this much strength.")
                .defineInRange("patrol_per_strength", 25.0, 1, 100);
        MAX_PATROL = builder
                .comment("The most patrols out from one anchor at a time.")
                .defineInRange("max_patrol", 4, 0, 50);
        DIRECTOR_RAIDS = builder
                .comment("Whether factions send raiding parties to enemy cores near players.")
                .define("raids", true);
        RAID_RANGE = builder
                .comment("Blocks an anchor's raiding party travels at most, to the core it raids.")
                .defineInRange("raid_range", 256.0, 32, 2048);
        RAID_MIN_STRENGTH = builder
                .comment("Strength an anchor needs before it sends raiders.")
                .defineInRange("raid_min_strength", 40.0, 0, 100);
        RAID_PARTY_MAX = builder
                .comment("The most raiders in one party. A party is worth 3 points per level of its target, and a",
                        "faction's parties together cost at most its power (all its anchors' strength) / 10.")
                .defineInRange("raid_party_max", 6, 1, 20);
        RAID_INTERVAL_DAYS = builder
                .comment("In-game days between two raiding parties from the same anchor.")
                .defineInRange("raid_interval_days", 1.0, 0, 365);
        RUIN_COUNT = builder
                .comment("Mobs from the ruin roster (config/worldwright/ruins.json) around each ruined anchor, at night or when a player is close.")
                .defineInRange("ruin_count", 3, 0, 50);
        LEADER_RETURN_DAYS = builder
                .comment("In-game days before a faction's killed leader (rank 5) is back at its seat.")
                .defineInRange("leader_return_days", 3.0, 0, 100);
        builder.pop();

        builder.push("expansion");
        ANCHOR_MIN_DISTANCE = builder
                .comment("Blocks a faction keeps between a new anchor and any other anchor.")
                .defineInRange("anchor_min_distance", 96.0, 16, 1024);
        SPAWN_DISTANCE = builder
                .comment("Blocks a faction keeps between a new anchor and the world spawn.")
                .defineInRange("spawn_distance", 256.0, 0, 4096);
        HOME_DISTANCE = builder
                .comment("Blocks a faction keeps between a new anchor and any player's bed or respawn point.")
                .defineInRange("home_distance", 128.0, 0, 4096);
        MAX_SLOPE = builder
                .comment("The most the ground may rise or fall, in blocks, across a new anchor's spot (16 blocks each way).")
                .defineInRange("max_slope", 6, 0, 64);
        EXPANSION = builder
                .comment("Factions found, upgrade and reclaim anchors by themselves. Off for servers that only want player-placed anchors.")
                .define("enabled", true);
        TURN_DAYS = builder
                .comment("In-game days between expansion turns. Each turn, every faction that can does one thing: reclaim, upgrade or found.")
                .defineInRange("turn_days", 3.0, 0.05, 100);
        KEEP_STRENGTH = builder
                .comment("Strength each anchor keeps when its faction pays for expansion. Only strength above this is power to spare.")
                .defineInRange("keep_strength", 10.0, 0, 100);
        POWER_PER_ANCHOR = builder
                .comment("A faction may hold one anchor, plus one more for each this much power (the strength of all its anchors).")
                .defineInRange("power_per_anchor", 40.0, 1, 10000);
        FOUND_COST = builder
                .comment("Power a faction spends to found a new camp.")
                .defineInRange("found_cost", 30.0, 0, 10000);
        RECLAIM_COST = builder
                .comment("Power a faction spends to reclaim a ruin.")
                .defineInRange("reclaim_cost", 20.0, 0, 10000);
        RECLAIM_DISTANCE = builder
                .comment("Blocks from one of its anchors within which a faction reclaims ruins.")
                .defineInRange("reclaim_distance", 192.0, 0, 4096);
        UPGRADE_FULL_DAYS = builder
                .comment("In-game days an anchor must have been at full strength before it goes up a tier.")
                .defineInRange("upgrade_full_days", 2.0, 0, 100);
        UPGRADE_COST_OUTPOST = builder.comment("Power spent to make a camp an outpost.").defineInRange("upgrade_cost_outpost", 20.0, 0, 10000);
        UPGRADE_COST_VILLAGE = builder.comment("Power spent to make an outpost a village.").defineInRange("upgrade_cost_village", 40.0, 0, 10000);
        UPGRADE_COST_FORTRESS = builder.comment("Power spent to make a village a fortress.").defineInRange("upgrade_cost_fortress", 80.0, 0, 10000);
        UPGRADE_COST_CAPITAL = builder.comment("Power spent to make a fortress a capital. Only the seat, and only one per faction.")
                .defineInRange("upgrade_cost_capital", 120.0, 0, 10000);
        WAR_DAYS = builder
                .comment("A faction that lost an anchor within this many in-game days, or has one raided now, is losing a war and doesn't expand.")
                .defineInRange("war_days", 3.0, 0, 100);
        SEATS = builder
                .comment("Every faction gets a seat, a village in the first dimension it lives in (the Overworld by default), when the world is created or the faction is new.",
                        "Factions that already hold land need none. Off by itself, or with expansion.")
                .define("seats", true);
        SEAT_DISTANCE = builder
                .comment("Blocks between one faction's seat and another's.")
                .defineInRange("seat_distance", 768.0, 0, 16384);
        SEAT_RANGE = builder
                .comment("The farthest from the world spawn, in blocks, that seats are looked for.")
                .defineInRange("seat_range", 2048.0, 64, 30000000);
        SEAT_STRENGTH = builder
                .comment("The strength a new seat starts with (a village's most is 80).")
                .defineInRange("seat_strength", 40.0, 0, 100);
        builder.pop();

        builder.push("travelers");
        TRAVELERS = builder
                .comment("Now and then a traveler comes by a player and tells them rumours about anchors nearby.",
                        "Needs Mobwright, for the traveler's look: see config/worldwright/travelers/README.txt.")
                .define("enabled", true);
        TRAVELER_NPC = builder
                .comment("The Mobwright NPC that comes as a traveler. It should belong to no faction.")
                .define("npc", "worldwright_traveler");
        TRAVELER_EVERY_DAYS = builder
                .comment("In-game days between travelers, for each player, give or take a quarter.")
                .defineInRange("every_days", 3.0, 0.05, 100);
        TRAVELER_STAY_MINUTES = builder
                .comment("Minutes a traveler stays before it moves on.")
                .defineInRange("stay_minutes", 10.0, 0.5, 600);
        TRAVELER_RUMOURS = builder
                .comment("Rumours a traveler tells each time a player talks to it.")
                .defineInRange("rumours", 3, 1, 20);
        TRAVELER_RANGE = builder
                .comment("Travelers know about anchors this many blocks around the player.")
                .defineInRange("range", 1536.0, 16, 100000);
        TRAVELER_NEWS_DAYS = builder
                .comment("Travelers tell what happened at an anchor for this many in-game days. Ruins older than that aren't news.")
                .defineInRange("news_days", 10.0, 0, 1000);
        builder.pop();

        builder.push("marches");
        MARCHES = builder
                .comment("Factions send groups across the world: raids, patrols, supplies and help. They travel whether or",
                        "not anyone is near, and stand in the world as mobs only near players. Needs Mobwright.",
                        "When off, raiding parties appear near their target instead, as set under [director].")
                .define("enabled", true);
        MARCH_ORDERS_MINUTES = builder
                .comment("Minutes between a faction's decisions to send a group.")
                .defineInRange("orders_minutes", 10.0, 0.1, 1440);
        MARCHES_PER_FACTION = builder
                .comment("The most groups a faction has out at once, in each dimension.")
                .defineInRange("max_per_faction", 3, 0, 50);
        MARCH_RANGE = builder
                .comment("The farthest a group is sent, in blocks.")
                .defineInRange("range", 1024.0, 32, 100000);
        MARCH_SPEED = builder
                .comment("Blocks a second a group travels while nobody is near.")
                .defineInRange("speed", 3.0, 0.1, 100);
        UNSEEN_CAPTURES = builder
                .comment("Raids that nobody sees can capture a weakened anchor. Never one a player placed, nor a faction's last.",
                        "When off, they only take strength.")
                .define("unseen_captures", true);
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
