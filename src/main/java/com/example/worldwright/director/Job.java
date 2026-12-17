package com.example.worldwright.director;

import javax.annotation.Nullable;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/** What a mob or NPC from the director is there for. */
public enum Job {
    /** Guards by a core. They stay while their anchor stands. */
    GARRISON,
    /** Walkers on the faction's land, near players. */
    PATROL,
    /** A party that walks to an enemy core and holds it. */
    RAID,
    /** Townsfolk by the core of an outpost or bigger, by day. */
    RESIDENT,
    /** Mobs around a ruined anchor. */
    RUIN,
    /**
     * Fighters called in to a fortress or capital under siege. They're picked from the garrison roster and walk in
     * from the faction's nearest other anchor.
     */
    REINFORCEMENT;

    /** What Mobwright mobs do when a roster doesn't say: they fight. */
    public static final Set<Job> FIGHTERS = EnumSet.of(GARRISON, PATROL, RAID);

    public String id() { return name().toLowerCase(Locale.ROOT); }

    @Nullable
    public static Job byId(String id) {
        for (Job job : values()) if (job.id().equals(id.toLowerCase(Locale.ROOT))) return job;
        return null;
    }

    /**
     * The jobs a Mobwright mob or NPC does when its roster doesn't say.
     *
     * @param npc  true for an NPC, false for a mob
     * @param role an NPC's role ("guard", "trader", "worker", "follower"), or null
     */
    public static Set<Job> defaults(boolean npc, @Nullable String role) {
        if (!npc) return FIGHTERS;
        if (role == null) return EnumSet.of(RESIDENT);
        return switch (role) {
            case "guard" -> EnumSet.of(GARRISON, PATROL);
            case "follower" -> EnumSet.noneOf(Job.class);
            default -> EnumSet.of(RESIDENT);
        };
    }
}
