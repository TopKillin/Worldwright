package com.example.worldwright.anchor;

import com.example.worldwright.WorldwrightConfig;

/**
 * The numbers conflict events work with, durations in ticks. {@link #current()} reads them from the server config,
 * or gives the defaults when the config isn't loaded (in tests, or before a world is open).
 */
public record ConflictRules(float raidStrengthLoss, long raidTicks, long captureGraceTicks, long captureCooldownTicks,
                            float reclaimStrength, long fallenTicks,
                            int captureTicks, double captureRadius, boolean playersCanCapture,
                            float foundStrength, boolean containerRaids, double raidRadius) {
    public static final long DAY = 24000;
    public static final ConflictRules DEFAULTS = new ConflictRules(30, DAY, 3 * DAY, DAY, 10, 30 * DAY, 1200, 16, true,
            30, true, 16);

    public static ConflictRules current() {
        if (!WorldwrightConfig.SPEC.isLoaded()) return DEFAULTS;
        return new ConflictRules(
                WorldwrightConfig.RAID_STRENGTH_LOSS.get().floatValue(),
                days(WorldwrightConfig.RAID_DAYS.get()),
                days(WorldwrightConfig.CAPTURE_GRACE_DAYS.get()),
                days(WorldwrightConfig.CAPTURE_COOLDOWN_DAYS.get()),
                WorldwrightConfig.RECLAIM_STRENGTH.get().floatValue(),
                days(WorldwrightConfig.FALLEN_DAYS.get()),
                WorldwrightConfig.CAPTURE_SECONDS.get() * 20,
                WorldwrightConfig.CAPTURE_RADIUS.get(),
                WorldwrightConfig.PLAYERS_CAN_CAPTURE.get(),
                WorldwrightConfig.FOUND_STRENGTH.get().floatValue(),
                WorldwrightConfig.CONTAINER_RAIDS.get(),
                WorldwrightConfig.RAID_RADIUS.get());
    }

    private static long days(double days) {
        return Math.round(days * DAY);
    }
}
