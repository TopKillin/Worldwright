package com.example.worldwright.expansion;

import com.example.worldwright.WorldwrightConfig;

/**
 * The numbers factions expand by. {@link #current()} reads them from the server config, or gives the defaults when
 * the config isn't loaded (in tests).
 *
 * @param anchorMinDistance blocks between a new anchor and any other
 * @param spawnDistance     blocks between a new anchor and the world spawn
 * @param homeDistance      blocks between a new anchor and any player's home
 * @param maxSlope          the most the ground may rise or fall across a new anchor's spot
 */
public record ExpansionRules(double anchorMinDistance, double spawnDistance, double homeDistance, int maxSlope) {
    public static final ExpansionRules DEFAULTS = new ExpansionRules(96, 256, 128, 6);

    public static ExpansionRules current() {
        if (!WorldwrightConfig.SPEC.isLoaded()) return DEFAULTS;
        return new ExpansionRules(WorldwrightConfig.ANCHOR_MIN_DISTANCE.get(), WorldwrightConfig.SPAWN_DISTANCE.get(),
                WorldwrightConfig.HOME_DISTANCE.get(), WorldwrightConfig.MAX_SLOPE.get());
    }
}
