package com.example.worldwright.director;

import com.example.worldwright.anchor.AnchorTier;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Reading roster files, picking from them, and the jobs Mobwright mobs and NPCs get by default. */
class RosterTest {
    @Test
    void readsEntriesAndSkipsBrokenOnes() {
        List<String> problems = new ArrayList<>();
        Roster roster = Roster.parse("""
                {"mobs": [
                  {"id": "bandit_archer", "weight": 3, "jobs": ["garrison", "raid"], "min_tier": "outpost"},
                  {"id": "bandit_trader"},
                  {"id": "bandit_chief", "min_tier": "palace"},
                  {"id": "bandit_dog", "jobs": ["patrol", "digging"]},
                  {"weight": 2}
                ]}""", id -> id.endsWith("trader") ? EnumSet.of(Job.RESIDENT) : Job.FIGHTERS, problems);

        assertEquals(List.of("bandit_archer", "bandit_trader", "bandit_dog"), roster.entries().stream().map(Roster.Entry::id).toList());
        Roster.Entry archer = roster.entries().getFirst();
        assertEquals(3, archer.weight());
        assertEquals(Set.of(Job.GARRISON, Job.RAID), archer.jobs());
        assertEquals(AnchorTier.OUTPOST, archer.minTier());
        assertEquals(Set.of(Job.RESIDENT), roster.entries().get(1).jobs(), "no jobs given: the defaults for its id");
        assertEquals(1, roster.entries().get(1).weight());
        assertEquals(Set.of(Job.PATROL), roster.entries().get(2).jobs(), "the unknown job is left out");
        assertEquals(3, problems.size(), problems.toString());
        assertEquals("file", roster.source());
    }

    @Test
    void brokenFilesGiveAnEmptyRosterAndSayWhy() {
        List<String> problems = new ArrayList<>();
        assertTrue(Roster.parse("{not json", id -> Job.FIGHTERS, problems).entries().isEmpty());
        assertTrue(Roster.parse("{\"guards\": []}", id -> Job.FIGHTERS, problems).entries().isEmpty());
        assertEquals(2, problems.size());
    }

    @Test
    void picksOnlyWhatFitsTheJobAndTier() {
        Roster roster = new Roster(List.of(
                new Roster.Entry("guard", 1, Set.of(Job.GARRISON), AnchorTier.CAMP),
                new Roster.Entry("champion", 5, Set.of(Job.GARRISON), AnchorTier.FORTRESS),
                new Roster.Entry("nobody", 0, Set.of(Job.PATROL), AnchorTier.CAMP)), "file");
        RandomSource random = RandomSource.create(7);
        for (int i = 0; i < 20; i++) assertEquals("guard", roster.pick(Job.GARRISON, AnchorTier.CAMP, entry -> true, random).id());
        assertNull(roster.pick(Job.PATROL, AnchorTier.CAPITAL, entry -> true, random), "weight 0 never comes");
        assertNull(roster.pick(Job.GARRISON, AnchorTier.CAMP, entry -> false, random), "nothing allowed");

        int champions = 0;
        for (int i = 0; i < 600; i++) if (roster.pick(Job.GARRISON, AnchorTier.CAPITAL, entry -> true, random).id().equals("champion")) champions++;
        assertTrue(champions > 440 && champions < 560, "5 to 1, so about 500 of 600: " + champions);
    }

    @Test
    void defaultJobsFollowWhatTheyAre() {
        assertEquals(Job.FIGHTERS, Job.defaults(false, null), "mobs fight");
        assertEquals(Set.of(Job.GARRISON, Job.PATROL), Job.defaults(true, "guard"));
        assertEquals(Set.of(Job.RESIDENT), Job.defaults(true, "trader"));
        assertEquals(Set.of(Job.RESIDENT), Job.defaults(true, "worker"));
        assertEquals(Set.of(Job.RESIDENT), Job.defaults(true, null));
        assertTrue(Job.defaults(true, "follower").isEmpty());
    }

    @Test
    void budgetsGrowWithStrength() {
        DirectorRules rules = DirectorRules.DEFAULTS;
        assertEquals(0, rules.garrisonBudget(19));
        assertEquals(2, rules.garrisonBudget(40));
        assertEquals(rules.maxGarrison(), rules.garrisonBudget(100));
        assertEquals(1, rules.patrolBudget(30));
        assertEquals(2, rules.partySize(40));
        assertEquals(2, rules.partySize(60));
        assertEquals(4, rules.partySize(100));
    }
}
