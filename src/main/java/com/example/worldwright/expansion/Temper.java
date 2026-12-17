package com.example.worldwright.expansion;

import javax.annotation.Nullable;
import java.util.Locale;

/** How a faction settles relative to its enemies. */
public enum Temper {
    /** Settles toward its enemies. */
    AGGRESSIVE,
    /** Settles away from them. */
    CAUTIOUS,
    /** Doesn't care. The default. */
    STEADY;

    public String id() { return name().toLowerCase(Locale.ROOT); }

    @Nullable
    public static Temper byId(String id) {
        for (Temper temper : values()) if (temper.id().equals(id)) return temper;
        return null;
    }
}
