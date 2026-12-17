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
                            double raidMinStrength, int raidPartyMax, long raidIntervalTicks, int ruinCount) {
    /** Guards, residents and ruin mobs appear at least this far from every player. */
    public static final double CORE_PLAYER_DISTANCE = 10;
    /** Every pass, a director mob that no longer belongs anywhere is removed once no player is this close. */
    public static final double UNSEEN_DISTANCE = 32;
    /** Patrols and raiders with no player this close are removed. */
    public static final double FORGET_DISTANCE = 128;

    public static final DirectorRules DEFAULTS = new DirectorRules(true, true, 400, 8, 64, 24, 20, 5, 25, 4,
            true, 256, 40, 5, ConflictRules.DAY, 3);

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
                WorldwrightConfig.RUIN_COUNT.get());
    }

    /** How many guards an anchor keeps at this much strength (already scaled by its state). */
    public int garrisonBudget(float strength) {
        return Math.min(maxGarrison, (int) Math.floor(strength / garrisonPerStrength));
    }

    public int patrolBudget(float strength) {
        return Math.min(maxPatrol, (int) Math.floor(strength / patrolPerStrength));
    }

    /** 2 raiders, plus one for every 25 strength above the minimum, up to the most allowed. */
    public int partySize(float strength) {
        return Math.max(2, Math.min(raidPartyMax, 2 + (int) Math.floor((strength - raidMinStrength) / 25)));
    }
}
