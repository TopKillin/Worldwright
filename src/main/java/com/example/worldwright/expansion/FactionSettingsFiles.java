package com.example.worldwright.expansion;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.director.Rosters;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The faction settings files in config/worldwright/factions. Read when the server starts and by /ww roster reload. */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class FactionSettingsFiles {
    private static final Map<String, FactionSettings> FILES = new HashMap<>();
    /** For tests: settings used instead of a faction's file. */
    private static final Map<String, FactionSettings> OVERRIDES = new HashMap<>();

    static final String README = """
            Faction settings: how each faction chooses where to settle.
            One file per faction, named after its id: bandits.json for the faction "bandits". Every key is optional.

            {
              "biomes": {
                "likes": ["minecraft:badlands", "#minecraft:is_savanna"],
                "avoids": ["#minecraft:is_ocean", "minecraft:snowy_plains"]
              },
              "temper": "aggressive",
              "expands": true,
              "seat": true,
              "structures": {"camp": "mypack:beast_camp"}
            }

            biomes.likes:  biome ids, or biome tags written with #. Land in these scores higher.
            biomes.avoids: the same. Land in these is used only when there's nowhere else.
            temper:        aggressive (settles toward its enemies), cautious (away from them),
                           or steady (doesn't care, the default).
            expands:       false keeps the faction from founding, upgrading or reclaiming anchors
                           by itself, for a faction that players run. True by default.
            seat:          false gives the faction no seat (its first village) when it is new.
                           True by default.
            structures:    for any tier (camp, outpost, village, fortress, capital), a structure
                           template from a data pack (data/<namespace>/structure/<path>.nbt, as
                           saved with a structure block) to build instead of Worldwright's own.
                           Put one of Worldwright's core blocks in it where the core goes; without
                           one, the core goes in the middle of its bottom layer. The template is
                           built whole, not on top of the tier below, and never over blocks that a
                           player placed.

            A faction without a file likes no biome in particular and is steady.
            Reload with /ww roster reload.
            """;

    private FactionSettingsFiles() {}

    public static FactionSettings of(String faction) {
        FactionSettings override = OVERRIDES.get(faction);
        if (override != null) return override;
        return FILES.getOrDefault(faction, FactionSettings.DEFAULT);
    }

    /** For tests: null puts the file (or the default) back. */
    public static void override(String faction, FactionSettings settings) {
        if (settings == null) OVERRIDES.remove(faction);
        else OVERRIDES.put(faction, settings);
    }

    public static Set<String> withFiles() {
        return Set.copyOf(FILES.keySet());
    }

    /** Reads every file again. Returns the problems found, as "factions/file: problem". */
    public static List<String> load() {
        List<String> problems = new ArrayList<>();
        FILES.clear();
        Path folder = Rosters.folder().resolve("factions");
        try {
            Files.createDirectories(folder);
            Path readme = folder.resolve("README.txt");
            if (!Files.exists(readme)) Files.writeString(readme, README, StandardCharsets.UTF_8);
        } catch (IOException e) {
            problems.add("factions: couldn't create the folder: " + e.getMessage());
            return problems;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.json")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                List<String> found = new ArrayList<>();
                FILES.put(name.substring(0, name.length() - ".json".length()),
                        FactionSettings.parse(Files.readString(file, StandardCharsets.UTF_8), found));
                for (String problem : found) problems.add("factions/" + name + ": " + problem);
            }
        } catch (IOException e) {
            problems.add("factions: " + e.getMessage());
        }
        return problems;
    }

    @SubscribeEvent
    static void started(ServerStartedEvent event) {
        for (String problem : load()) WorldwrightMod.LOGGER.warn("Faction settings problem in {}", problem);
    }
}
