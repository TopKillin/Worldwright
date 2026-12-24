package com.example.worldwright.director;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.link.MobwrightLink;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where rosters come from, for each faction:
 * <ol>
 *     <li>config/worldwright/rosters/&lt;faction id&gt;.json, if there is one;</li>
 *     <li>otherwise every Mobwright mob and NPC of that faction, at weight 1, with jobs from {@link Job#defaults}.</li>
 * </ol>
 * Ruined anchors use config/worldwright/ruins.json, or a few ordinary monsters without it.
 * Files are read when the server starts and with /ww roster reload.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class Rosters {
    private static final Map<String, Roster> FILES = new HashMap<>();
    private static final Map<String, Roster> OVERRIDES = new HashMap<>();
    private static Roster ruinsFile;

    static final Roster DEFAULT_RUINS = new Roster(List.of(
            new Roster.Entry("minecraft:zombie", 3, Set.of(Job.RUIN), AnchorTier.CAMP),
            new Roster.Entry("minecraft:skeleton", 2, Set.of(Job.RUIN), AnchorTier.CAMP),
            new Roster.Entry("minecraft:spider", 1, Set.of(Job.RUIN), AnchorTier.CAMP)), "default");

    private static final String README = """
            Rosters say which mobs and NPCs Worldwright's director brings in for a faction.
            One file per faction, named after its id: bandits.json for the faction "bandits".
            Without a file, a faction gets every Mobwright mob and NPC whose faction it is.

            {
              "mobs": [
                {"id": "bandit_archer", "weight": 3, "jobs": ["garrison", "patrol", "raid"]},
                {"id": "bandit_chief", "weight": 1, "jobs": ["garrison"], "min_tier": "fortress", "rank": 3},
                {"id": "bandit_trader", "jobs": ["resident"]}
              ]
            }

            id:       a Mobwright mob or NPC id, or an ordinary mob like "minecraft:pillager"
                      (ordinary mobs belong to no faction, so they don't count in sieges)
            weight:   3 comes three times as often as 1. Default 1
            jobs:     garrison (guards by a core), patrol (on the faction's land), raid (parties that go for
                      enemy cores), resident (by the core of an outpost or bigger, by day).
                      Default: garrison, patrol and raid for mobs; garrison and patrol for guard NPCs;
                      resident for other NPCs; nothing for followers
            min_tier: camp, outpost, village, fortress or capital. Default camp
            rank:     1 (a foot soldier) to 5 (the faction's leader). Default: its rank in its Mobwright
                      file, or 1. Guards and raiding parties are bought with points (rank 1 costs 1, then
                      2, 4, 8 and 16), and a place's tier caps the rank: a camp gets rank 1, a fortress up
                      to 4. The one rank 5 lives at the faction's seat

            ruins.json, one folder up, is the roster for ruined anchors, in the same form without jobs.
            Reload with /ww roster reload.
            """;

    private Rosters() {}

    public static Path folder() {
        return FMLPaths.CONFIGDIR.get().resolve(WorldwrightMod.MODID);
    }

    /** The roster in use for a faction. Empty if it has no file and Mobwright has nothing for it. */
    public static Roster of(String faction) {
        Roster roster = OVERRIDES.get(faction);
        if (roster == null) roster = FILES.get(faction);
        return roster != null ? roster : fromMobwright(faction);
    }

    public static Roster ruins() {
        Roster roster = OVERRIDES.get(Job.RUIN.id());
        if (roster == null) roster = ruinsFile;
        return roster != null ? roster : DEFAULT_RUINS;
    }

    /** For tests: use this roster for a faction (or for ruins, with "ruin"), or stop doing so with null. */
    public static void override(String faction, Roster roster) {
        if (roster == null) OVERRIDES.remove(faction);
        else OVERRIDES.put(faction, roster);
    }

    static Roster fromMobwright(String faction) {
        List<Roster.Entry> entries = new ArrayList<>();
        for (MobwrightLink.Member member : MobwrightLink.members()) {
            if (!member.faction().equals(faction)) continue;
            Set<Job> jobs = Job.defaults(member.npc(), member.role());
            if (!jobs.isEmpty()) entries.add(new Roster.Entry(member.id(), 1, Set.copyOf(jobs), AnchorTier.CAMP, member.rank()));
        }
        return new Roster(List.copyOf(entries), "mobwright");
    }

    /** The jobs an id gets when its roster entry doesn't name any. */
    static Set<Job> defaultJobs(String id) {
        for (MobwrightLink.Member member : MobwrightLink.members())
            if (member.id().equals(id)) return Job.defaults(member.npc(), member.role());
        return Job.FIGHTERS;
    }

    /** The rank an id gets when its roster entry doesn't set one: its rank in Mobwright, or 1. */
    static int defaultRank(String id) {
        for (MobwrightLink.Member member : MobwrightLink.members())
            if (member.id().equals(id)) return member.rank();
        return 1;
    }

    /** Reads every roster file again. Returns the problems found, as "file: problem". */
    public static List<String> load() {
        List<String> problems = new ArrayList<>();
        FILES.clear();
        ruinsFile = null;
        Path rosters = folder().resolve("rosters");
        try {
            Files.createDirectories(rosters);
            Path readme = rosters.resolve("README.txt");
            if (!Files.exists(readme)) Files.writeString(readme, README, StandardCharsets.UTF_8);
        } catch (IOException e) {
            problems.add("rosters: couldn't create the folder: " + e.getMessage());
            return problems;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(rosters, "*.json")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                String faction = name.substring(0, name.length() - ".json".length());
                List<String> found = new ArrayList<>();
                FILES.put(faction, Roster.parse(Files.readString(file, StandardCharsets.UTF_8), Rosters::defaultJobs, Rosters::defaultRank, found));
                for (String problem : found) problems.add("rosters/" + name + ": " + problem);
            }
        } catch (IOException e) {
            problems.add("rosters: " + e.getMessage());
        }
        Path ruins = folder().resolve("ruins.json");
        if (Files.exists(ruins)) {
            try {
                List<String> found = new ArrayList<>();
                Roster read = Roster.parse(Files.readString(ruins, StandardCharsets.UTF_8), id -> EnumSet.of(Job.RUIN), found);
                // Everything in the ruins file is there for ruins, whatever jobs it names.
                ruinsFile = new Roster(read.entries().stream()
                        .map(entry -> new Roster.Entry(entry.id(), entry.weight(), Set.of(Job.RUIN), entry.minTier())).toList(), "file");
                for (String problem : found) problems.add("ruins.json: " + problem);
            } catch (IOException e) {
                problems.add("ruins.json: " + e.getMessage());
            }
        }
        return problems;
    }

    /** Factions that have a roster file. */
    public static Set<String> withFiles() {
        return Set.copyOf(FILES.keySet());
    }

    @SubscribeEvent
    static void started(ServerStartedEvent event) {
        for (String problem : load()) WorldwrightMod.LOGGER.warn("Roster problem in {}", problem);
    }
}
