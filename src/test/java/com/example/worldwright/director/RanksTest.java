package com.example.worldwright.director;

import com.example.worldwright.anchor.AnchorTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The numbers from the design doc's table in "Ranks, levels and power". */
class RanksTest {
    private static final Set<Integer> ALL = Set.of(1, 2, 3, 4, 5);

    @Test
    void costsDoubleWithEachRank() {
        assertEquals(List.of(1, 2, 4, 8, 16), List.of(Ranks.cost(1), Ranks.cost(2), Ranks.cost(3), Ranks.cost(4), Ranks.cost(5)));
        assertEquals(15, Ranks.cost(List.of(4, 3, 2, 1)));
    }

    @Test
    void levelsCapTheRankButNeverAtTheLeader() {
        assertEquals(1, Ranks.maxRank(AnchorTier.CAMP));
        assertEquals(3, Ranks.maxRank(AnchorTier.VILLAGE));
        assertEquals(4, Ranks.maxRank(AnchorTier.FORTRESS));
        assertEquals(4, Ranks.maxRank(AnchorTier.CAPITAL));
    }

    @Test
    void guardPointsAtFullStrengthMatchTheTable() {
        assertEquals(2, Ranks.guardPoints(40, AnchorTier.CAMP, 20));
        assertEquals(6, Ranks.guardPoints(60, AnchorTier.OUTPOST, 20));
        assertEquals(12, Ranks.guardPoints(80, AnchorTier.VILLAGE, 20));
        assertEquals(20, Ranks.guardPoints(100, AnchorTier.FORTRESS, 20));
        assertEquals(25, Ranks.guardPoints(100, AnchorTier.CAPITAL, 20));
        assertEquals(0, Ranks.guardPoints(19, AnchorTier.FORTRESS, 20));
    }

    @Test
    void raidAndReinforcementPointsMatchTheTable() {
        assertEquals(3, Ranks.raidPoints(AnchorTier.CAMP));
        assertEquals(9, Ranks.raidPoints(AnchorTier.VILLAGE));
        assertEquals(15, Ranks.raidPoints(AnchorTier.CAPITAL));
        assertEquals(0, Ranks.reinforcementPoints(AnchorTier.VILLAGE, true));
        assertEquals(8, Ranks.reinforcementPoints(AnchorTier.FORTRESS, false));
        assertEquals(10, Ranks.reinforcementPoints(AnchorTier.CAPITAL, false));
        assertEquals(15, Ranks.reinforcementPoints(AnchorTier.CAPITAL, true));
    }

    @Test
    void buyingTakesOneOfEachRankFromTheTopThenFoot() {
        assertEquals(List.of(1, 1), Ranks.buy(2, 1, 8, ALL), "a camp");
        assertEquals(List.of(3, 2, 1, 1, 1), Ranks.buy(9, 3, 6, ALL), "a party for a village: a lieutenant leads");
        assertEquals(List.of(4, 3, 2, 1, 1, 1, 1, 1), Ranks.buy(20, 4, 8, ALL), "a fortress, up to 8 heads");
        assertEquals(List.of(4, 3, 2, 1), Ranks.buy(15, 5, 8, ALL), "never the leader");
    }

    @Test
    void buyingMakesDoWithTheRanksARosterHas() {
        assertEquals(List.of(2, 2, 2), Ranks.buy(7, 4, 8, Set.of(2)), "only rank 2: as many as the points pay for");
        assertEquals(List.of(3, 1, 1, 1, 1), Ranks.buy(8, 4, 8, Set.of(1, 3)));
        assertTrue(Ranks.buy(3, 1, 8, Set.of(2, 3)).isEmpty(), "nothing low enough for a camp");
        assertTrue(Ranks.buy(20, 4, 8, Set.of()).isEmpty());
        assertTrue(Ranks.buy(0, 4, 8, ALL).isEmpty());
    }
}
