package com.example.worldwright.director;

import com.example.worldwright.WorldwrightConfig;
import com.example.worldwright.anchor.ConflictRules;

/**
 * The numbers the director works with, durations in ticks. {@link #current()} reads them from the server config,
 * or gives the defaults when the config isn't loaded (in tests, or before a world is open).
 */
public record DirectorRules(boolean enabled, boolean holdBackMonsters, int interval, int maxSpawnsPerPass, double range,
                            double minPlayerDistance, double garrisonPerStrength, int maxGarrison,
                            double patrolPerStrength, int maxPatrol, boolean raids, double raidRange,
                            double raidMinStrength, int raidPartyMax, long raidIntervalTicks, int ruinCount,
                            long leaderReturnTicks) {
    /** Guards, residents and ruin mobs appear at least this far from every player. */
    public static final double CORE_PLAYER_DISTANCE = 10;
    /** Every pass, a director mob that no longer belongs anywhere is removed once no player is this close. */
    public static final double UNSEEN_DISTANCE = 32;
    /** Patrols and raiders with no player this close are removed. */
    public static final double FORGET_DISTANCE = 128;

    public static final DirectorRules DEFAULTS = new DirectorRules(true, true, 400, 8, 64, 24, 20, 8, 25, 4,
            true, 256, 40, 6, ConflictRules.DAY, 3, 3 * ConflictRules.DAY);

    public static DirectorRules current() {
        if (!WorldwrightConfig.SPEC.isLoaded()) return DEFAULTS;
        return new DirectorRules(
                WorldwrightConfig.DIRECTOR.get(),
                WorldwrightConfig.HOLD_BACK_MONSTERS.get(),
                WorldwrightConfig.DIRECTOR_INTERVAL.get(),
                WorldwrightConfig.MAX_SPAWNS_PER_PASS.get(),
                WorldwrightConfig.DIRECTOR_RANGE.get(),
                WorldwrightConfig.MIN_PLAYER_DISTANCE.get(),
                WorldwrightConfig.GARRISON_PER_STRENGTH.get(),
                WorldwrightConfig.MAX_GARRISON.get(),
                WorldwrightConfig.PATROL_PER_STRENGTH.get(),
                WorldwrightConfig.MAX_PATROL.get(),
                WorldwrightConfig.DIRECTOR_RAIDS.get(),
                WorldwrightConfig.RAID_RANGE.get(),
                WorldwrightConfig.RAID_MIN_STRENGTH.get(),
                WorldwrightConfig.RAID_PARTY_MAX.get(),
                Math.round(WorldwrightConfig.RAID_INTERVAL_DAYS.get() * ConflictRules.DAY),
                WorldwrightConfig.RUIN_COUNT.get(),
                Math.round(WorldwrightConfig.LEADER_RETURN_DAYS.get() * ConflictRules.DAY));
    }

    /** The same without raiding parties of the director's own, for when marches bring the raids. */
    public DirectorRules withoutRaids() {
        return new DirectorRules(enabled, holdBackMonsters, interval, maxSpawnsPerPass, range, minPlayerDistance,
                garrisonPerStrength, maxGarrison, patrolPerStrength, maxPatrol, false, raidRange, raidMinStrength,
                raidPartyMax, raidIntervalTicks, ruinCount, leaderReturnTicks);
    }

    /** An anchor's guard points at this much strength (already scaled by its state). See {@link Ranks}. */
    public int guardPoints(float strength, com.example.worldwright.anchor.AnchorTier tier) {
        return Ranks.guardPoints(strength, tier, garrisonPerStrength);
    }

    public int patrolBudget(float strength) {
        return Math.min(maxPatrol, (int) Math.floor(strength / patrolPerStrength));
    }
}
