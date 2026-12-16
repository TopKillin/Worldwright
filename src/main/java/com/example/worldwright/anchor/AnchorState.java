package com.example.worldwright.anchor;

import java.util.Locale;

/** What has happened to an anchor lately, and how much of its strength it projects because of that. */
public enum AnchorState {
    ACTIVE(1f),
    /** Recently raided. Goes back to active after a while. */
    RAIDED(0.5f),
    /** Owner just changed. Goes back to active after a grace period. */
    CAPTURED(0.25f),
    /** Destroyed and ownerless. Only a reclaim brings it back. */
    RUINED(0f);

    public final float factor;

    AnchorState(float factor) { this.factor = factor; }

    public String id() { return name().toLowerCase(Locale.ROOT); }

    static AnchorState byId(String id) {
        for (AnchorState state : values()) if (state.id().equals(id)) return state;
        return ACTIVE;
    }
}
