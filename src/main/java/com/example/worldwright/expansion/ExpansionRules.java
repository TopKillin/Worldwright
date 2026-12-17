package com.example.worldwright.expansion;

import com.example.worldwright.WorldwrightConfig;
import com.example.worldwright.anchor.AnchorTier;

/**
 * The numbers factions expand by, durations in ticks. {@link #current()} reads them from the server config, or gives
 * the defaults when the config isn't loaded (in tests).
 *
 * @param anchorMinDistance blocks between a new anchor and any other
 * @param spawnDistance     blocks between a new anchor and the world spawn
 * @param homeDistance      blocks between a new anchor and any player's home
 * @param maxSlope          the most the ground may rise or fall across a new anchor's spot
 * @param enabled           whether factions expand at all
 * @param turnTicks         time between expansion turns
 * @param keepStrength      strength each anchor keeps when its faction pays
 * @param powerPerAnchor    one anchor more for each this much power
 * @param upgradeCosts      power to reach outpost, village, fortress and capital
 * @param warTicks          how long after losing an anchor a faction doesn't expand
 * @param seats             whether new factions get a seat
 * @param seatDistance      blocks between seats
 * @param seatRange         the farthest from the world spawn a seat goes
 */
public record ExpansionRules(double anchorMinDistance, double spawnDistance, double homeDistance, int maxSlope,
                             boolean enabled, long turnTicks, float keepStrength, float powerPerAnchor,
                             float foundCost, float reclaimCost, double reclaimDistance, long upgradeFullTicks,
                             float[] upgradeCosts, long warTicks,
                             boolean seats, double seatDistance, double seatRange, float seatStrength) {
    public static final long DAY = 24000;
    public static final ExpansionRules DEFAULTS = new ExpansionRules(96, 256, 128, 6,
            true, 3 * DAY, 10, 40, 30, 20, 192, 2 * DAY, new float[]{20, 40, 80, 120}, 3 * DAY,
            true, 768, 2048, 40);

    public static ExpansionRules current() {
        if (!WorldwrightConfig.SPEC.isLoaded()) return DEFAULTS;
        return new ExpansionRules(WorldwrightConfig.ANCHOR_MIN_DISTANCE.get(), WorldwrightConfig.SPAWN_DISTANCE.get(),
                WorldwrightConfig.HOME_DISTANCE.get(), WorldwrightConfig.MAX_SLOPE.get(),
                WorldwrightConfig.EXPANSION.get(), days(WorldwrightConfig.TURN_DAYS.get()),
                WorldwrightConfig.KEEP_STRENGTH.get().floatValue(), WorldwrightConfig.POWER_PER_ANCHOR.get().floatValue(),
                WorldwrightConfig.FOUND_COST.get().floatValue(), WorldwrightConfig.RECLAIM_COST.get().floatValue(),
                WorldwrightConfig.RECLAIM_DISTANCE.get(), days(WorldwrightConfig.UPGRADE_FULL_DAYS.get()),
                new float[]{WorldwrightConfig.UPGRADE_COST_OUTPOST.get().floatValue(), WorldwrightConfig.UPGRADE_COST_VILLAGE.get().floatValue(),
                        WorldwrightConfig.UPGRADE_COST_FORTRESS.get().floatValue(), WorldwrightConfig.UPGRADE_COST_CAPITAL.get().floatValue()},
                days(WorldwrightConfig.WAR_DAYS.get()),
                WorldwrightConfig.SEATS.get(), WorldwrightConfig.SEAT_DISTANCE.get(), WorldwrightConfig.SEAT_RANGE.get(),
                WorldwrightConfig.SEAT_STRENGTH.get().floatValue());
    }

    /** What it costs to raise an anchor to this tier. */
    public float upgradeCost(AnchorTier to) {
        return upgradeCosts[Math.max(0, Math.min(upgradeCosts.length - 1, to.ordinal() - 1))];
    }

    private static long days(double days) {
        return Math.round(days * DAY);
    }
}
