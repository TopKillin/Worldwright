package com.example.worldwright.director;

import com.example.worldwright.anchor.AnchorTier;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Ranks, levels and points (M2 design doc, "Ranks, levels and power").
 * <ul>
 *     <li>A rank is 1 (a foot soldier) to 5 (the faction's leader). One member costs 1, 2, 4, 8 or 16 points.</li>
 *     <li>A place's level is its anchor tier: camp 1 to capital 5. It caps the rank there, never above 4:
 *     rank 5 is the leader's alone, who lives at the faction's seat whatever its level.</li>
 *     <li>Guards and raiding parties are bought with points by {@link #buy}.</li>
 * </ul>
 */
public final class Ranks {
    public static final int LEADER = 5;
    /** The highest rank that isn't the leader. */
    public static final int HIGHEST = 4;
    /** A raiding party is worth this many points per level of its target. */
    public static final int RAID_POINTS_PER_LEVEL = 3;
    /** All of a faction's raiding parties together cost at most its power divided by this. */
    public static final int POWER_PER_POINT = 10;
    /** Reinforcements are worth this many points per level of the place under siege, or {@link #SEAT_REINFORCEMENTS_PER_LEVEL} at the seat. */
    public static final int REINFORCEMENTS_PER_LEVEL = 2;
    public static final int SEAT_REINFORCEMENTS_PER_LEVEL = 3;
    /** Each reinforcement point takes this much strength from the faction's other anchors. */
    public static final float STRENGTH_PER_REINFORCEMENT = 2;
    /** Paying for reinforcements never takes an anchor below this strength. */
    public static final float KEEP_STRENGTH = 10;

    private Ranks() {}

    /** What one member of this rank costs: 1, 2, 4, 8 or 16 points. */
    public static int cost(int rank) {
        return 1 << (Math.max(1, Math.min(LEADER, rank)) - 1);
    }

    public static int cost(List<Integer> ranks) {
        int total = 0;
        for (int rank : ranks) total += cost(rank);
        return total;
    }

    /** Camp 1, outpost 2, village 3, fortress 4, capital 5. */
    public static int level(AnchorTier tier) {
        return tier.ordinal() + 1;
    }

    /** The highest rank that comes to a place of this tier, leaving out the leader. */
    public static int maxRank(AnchorTier tier) {
        return Math.min(level(tier), HIGHEST);
    }

    /** An anchor's guard points: one per {@code strengthPerPoint} strength (rounded down), times its level. */
    public static int guardPoints(float strength, AnchorTier tier, double strengthPerPoint) {
        return (int) Math.floor(strength / strengthPerPoint) * level(tier);
    }

    /** What a raiding party sent at a place of this tier is worth. */
    public static int raidPoints(AnchorTier target) {
        return RAID_POINTS_PER_LEVEL * level(target);
    }

    /** What reinforcements for a place of this tier are worth. 0 below a fortress. */
    public static int reinforcementPoints(AnchorTier tier, boolean seat) {
        if (tier.ordinal() < AnchorTier.FORTRESS.ordinal()) return 0;
        return (seat ? SEAT_REINFORCEMENTS_PER_LEVEL : REINFORCEMENTS_PER_LEVEL) * level(tier);
    }

    /**
     * What {@code points} buy, highest rank first: one member of each rank from {@code maxRank} down that the
     * roster has and the points still pay for, then as many of the cheapest rank it has as are left, up to
     * {@code maxHeads} in all. Empty if the roster has none of these ranks.
     *
     * @param available the ranks the roster has for this job and place
     */
    public static List<Integer> buy(int points, int maxRank, int maxHeads, Set<Integer> available) {
        List<Integer> bought = new ArrayList<>();
        int left = points;
        for (int rank = Math.min(maxRank, HIGHEST); rank >= 1 && bought.size() < maxHeads; rank--) {
            if (!available.contains(rank) || cost(rank) > left) continue;
            bought.add(rank);
            left -= cost(rank);
        }
        int cheapest = 0;
        for (int rank = 1; rank <= Math.min(maxRank, HIGHEST); rank++) {
            if (available.contains(rank)) {
                cheapest = rank;
                break;
            }
        }
        while (cheapest > 0 && cost(cheapest) <= left && bought.size() < maxHeads) {
            bought.add(cheapest);
            left -= cost(cheapest);
        }
        bought.sort((a, b) -> b - a);
        return bought;
    }
}
