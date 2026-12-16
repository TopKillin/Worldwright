package com.example.worldwright.api;

import com.example.worldwright.anchor.Anchor;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.Event;

import javax.annotation.Nullable;

/**
 * Posted on the NeoForge game bus after something happened to an anchor: it was founded, raided, captured, razed,
 * reclaimed or removed. The anchor already shows the new state. Read-only: it can't be canceled.
 */
public class AnchorStateChangedEvent extends Event {
    private final ServerLevel level;
    private final Anchor anchor;
    private final String type;
    @Nullable private final String faction;
    @Nullable private final String from;
    private final String cause;

    public AnchorStateChangedEvent(ServerLevel level, Anchor anchor, String type, @Nullable String faction,
                                   @Nullable String from, String cause) {
        this.level = level;
        this.anchor = anchor;
        this.type = type;
        this.faction = faction;
        this.from = from;
        this.cause = cause;
    }

    public ServerLevel level() { return level; }
    public Anchor anchor() { return anchor; }
    /** One of the chronicle types: found, raid, capture, raze, reclaim or anchor_removed. */
    public String type() { return type; }
    /** The faction that did it (the new owner for found, capture and reclaim), if known. */
    @Nullable public String faction() { return faction; }
    /** The owner before, for raid, capture, raze and anchor_removed. */
    @Nullable public String from() { return from; }
    /** Who or what did it: "player:&lt;uuid&gt;", "npc:&lt;entity type&gt;", "command", "sim", "destroyed", ... */
    public String cause() { return cause; }
}
