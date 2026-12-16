package com.example.worldwright.territory;

import com.example.worldwright.WorldwrightConfig;

/**
 * The numbers the influence pass works with. {@link #current()} reads them from the server config,
 * or gives the defaults when the config isn't loaded (in tests, or before a world is open).
 */
public record SimRules(int passInterval, float decayPerPass, float claimThreshold, float margin, float loseThreshold) {
    public static final SimRules DEFAULTS = new SimRules(1200, 0.5f, 25, 15, 20);

    public static SimRules current() {
        if (!WorldwrightConfig.SPEC.isLoaded()) return DEFAULTS;
        return new SimRules(
                WorldwrightConfig.PASS_INTERVAL.get(),
                WorldwrightConfig.DECAY_PER_PASS.get().floatValue(),
                WorldwrightConfig.CLAIM_THRESHOLD.get().floatValue(),
                WorldwrightConfig.MARGIN.get().floatValue(),
                WorldwrightConfig.LOSE_THRESHOLD.get().floatValue());
    }

    /** A full in-game day is 24000 ticks. */
    public float passesPerDay() {
        return 24000f / passInterval;
    }
}
