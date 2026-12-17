package com.example.worldwright.director;

import com.example.worldwright.anchor.AnchorTier;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonParseException;
import net.minecraft.util.RandomSource;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Who can come for one faction, or for ruins.
 *
 * @param source where it came from: "file", "mobwright" or "default"
 */
public record Roster(List<Entry> entries, String source) {
    public static final Roster EMPTY = new Roster(List.of(), "none");

    /**
     * @param id      a Mobwright mob or NPC id, or an ordinary mob's id like "minecraft:zombie"
     * @param weight  3 comes three times as often as 1
     * @param minTier the smallest anchor that can have it
     * @param rank    1 (a foot soldier) to 5 (the leader), see {@link Ranks}
     */
    public record Entry(String id, int weight, Set<Job> jobs, AnchorTier minTier, int rank) {
        /** A rank 1 entry. */
        public Entry(String id, int weight, Set<Job> jobs, AnchorTier minTier) {
            this(id, weight, jobs, minTier, 1);
        }

        public boolean fits(Job job, AnchorTier tier) {
            return weight > 0 && jobs.contains(job) && tier.ordinal() >= minTier.ordinal();
        }
    }

    /** Picks an entry for a job by weight, from those {@code allowed} lets through. Null if none fits. */
    @Nullable
    public Entry pick(Job job, AnchorTier tier, Predicate<Entry> allowed, RandomSource random) {
        List<Entry> fitting = new ArrayList<>();
        int total = 0;
        for (Entry entry : entries) {
            if (!entry.fits(job, tier) || !allowed.test(entry)) continue;
            fitting.add(entry);
            total += entry.weight();
        }
        if (total == 0) return null;
        int roll = random.nextInt(total);
        for (Entry entry : fitting) {
            roll -= entry.weight();
            if (roll < 0) return entry;
        }
        return fitting.getLast();
    }

    /** The ranks this roster has for a job at an anchor of this tier. */
    public Set<Integer> ranks(Job job, AnchorTier tier) {
        Set<Integer> ranks = new java.util.TreeSet<>();
        for (Entry entry : entries) if (entry.fits(job, tier)) ranks.add(entry.rank());
        return ranks;
    }

    public boolean has(Job job) {
        for (Entry entry : entries) if (entry.jobs().contains(job)) return true;
        return false;
    }

    /**
     * Reads a roster file:
     * <pre>{"mobs": [{"id": "bandit_archer", "weight": 3, "jobs": ["garrison", "raid"], "min_tier": "outpost", "rank": 2}]}</pre>
     * Only "id" is needed. Entries without "jobs" get {@code defaultJobs} for their id, and without "rank"
     * {@code defaultRank}. Broken entries are skipped, each with a line in {@code problems}.
     */
    public static Roster parse(String json, Function<String, Set<Job>> defaultJobs, List<String> problems) {
        return parse(json, defaultJobs, id -> 1, problems);
    }

    public static Roster parse(String json, Function<String, Set<Job>> defaultJobs, ToIntFunction<String> defaultRank,
                               List<String> problems) {
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            problems.add("not valid JSON: " + e.getMessage());
            return new Roster(List.of(), "file");
        }
        JsonArray mobs = root.isJsonObject() && root.getAsJsonObject().get("mobs") instanceof JsonArray array ? array : null;
        if (mobs == null) {
            problems.add("needs a \"mobs\" list");
            return new Roster(List.of(), "file");
        }
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < mobs.size(); i++) {
            String where = "mobs[" + i + "]: ";
            if (!(mobs.get(i) instanceof JsonObject mob) || !mob.has("id")) {
                problems.add(where + "needs an \"id\"");
                continue;
            }
            try {
                String id = mob.get("id").getAsString();
                int weight = mob.has("weight") ? mob.get("weight").getAsInt() : 1;
                AnchorTier tier = AnchorTier.CAMP;
                if (mob.has("min_tier")) {
                    tier = AnchorTier.byId(mob.get("min_tier").getAsString());
                    if (tier == null) {
                        problems.add(where + "unknown min_tier \"" + mob.get("min_tier").getAsString() + "\"");
                        continue;
                    }
                }
                Set<Job> jobs = EnumSet.noneOf(Job.class);
                if (mob.has("jobs")) {
                    for (JsonElement element : mob.getAsJsonArray("jobs")) {
                        Job job = Job.byId(element.getAsString());
                        if (job == null) problems.add(where + "unknown job \"" + element.getAsString() + "\"");
                        else jobs.add(job);
                    }
                } else {
                    jobs.addAll(defaultJobs.apply(id));
                }
                int rank = mob.has("rank") ? mob.get("rank").getAsInt() : defaultRank.applyAsInt(id);
                if (weight < 0) problems.add(where + "weight can't be below 0");
                else if (rank < 1 || rank > Ranks.LEADER) problems.add(where + "rank must be 1 to " + Ranks.LEADER);
                else entries.add(new Entry(id, weight, Set.copyOf(jobs), tier, rank));
            } catch (RuntimeException e) {
                problems.add(where + e.getMessage());
            }
        }
        return new Roster(List.copyOf(entries), "file");
    }
}
