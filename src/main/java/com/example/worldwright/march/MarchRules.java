package com.example.worldwright.march;

import com.example.worldwright.WorldwrightConfig;

/**
 * The numbers marches work with. {@link #current()} reads them from the server config, or gives the defaults when the
 * config isn't loaded (in tests, or before a world is open).
 *
 * @param orderSeconds   seconds between a faction's decisions to send a group
 * @param maxPerFaction  the most groups a faction has out at once in a dimension
 * @param range          the farthest a group is sent, in blocks
 * @param speed          blocks a second a group travels while nobody is near
 * @param unseenCaptures whether raids nobody sees can capture a weakened anchor
 */
public record MarchRules(boolean enabled, int orderSeconds, int maxPerFaction, double range, double speed, boolean unseenCaptures) {
    /** A group takes shape once a player is this close to it, */
    public static final double APPEAR_DISTANCE = 96;
    /** and goes back to being only data once none is this close to any of its members. */
    public static final double FADE_DISTANCE = 128;

    public static final MarchRules DEFAULTS = new MarchRules(true, 600, 3, 1024, 3, true);

    public static MarchRules current() {
        if (!WorldwrightConfig.SPEC.isLoaded()) return DEFAULTS;
        return new MarchRules(WorldwrightConfig.MARCHES.get(),
                Math.max(1, (int) Math.round(WorldwrightConfig.MARCH_ORDERS_MINUTES.get() * 60)),
                WorldwrightConfig.MARCHES_PER_FACTION.get(), WorldwrightConfig.MARCH_RANGE.get(),
                WorldwrightConfig.MARCH_SPEED.get(), WorldwrightConfig.UNSEEN_CAPTURES.get());
    }
}
