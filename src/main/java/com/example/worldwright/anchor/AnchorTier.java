package com.example.worldwright.anchor;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * How big an anchor is. These are the defaults from the design doc; the config can change them later.
 *
 * @param radius      how many cells around its own cell it reaches
 * @param gainPerDay  strength gained per in-game day while active
 * @param maxStrength the most strength it can build up, out of 100
 */
public enum AnchorTier {
    CAMP(1, 5, 40),
    OUTPOST(2, 8, 60),
    VILLAGE(3, 10, 80),
    FORTRESS(5, 12, 100),
    CAPITAL(8, 15, 100);

    public final int radius;
    public final float gainPerDay;
    public final float maxStrength;

    AnchorTier(int radius, float gainPerDay, float maxStrength) {
        this.radius = radius;
        this.gainPerDay = gainPerDay;
        this.maxStrength = maxStrength;
    }

    public String id() { return name().toLowerCase(Locale.ROOT); }

    /** "Outpost". */
    public String displayName() { return name().charAt(0) + name().substring(1).toLowerCase(Locale.ROOT); }

    @Nullable
    public static AnchorTier byId(String id) {
        for (AnchorTier tier : values()) if (tier.id().equals(id)) return tier;
        return null;
    }
}
