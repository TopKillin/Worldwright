package com.example.worldwright.api;

import com.example.worldwright.territory.CellPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.Event;

import javax.annotation.Nullable;

/**
 * Posted on the NeoForge game bus when an influence pass changes who controls a cell, or whether it is contested.
 * One event per cell. Read-only.
 */
public class CellControlChangedEvent extends Event {
    private final ServerLevel level;
    private final long cell;
    @Nullable private final String from;
    @Nullable private final String to;
    private final boolean contested;

    public CellControlChangedEvent(ServerLevel level, long cell, @Nullable String from, @Nullable String to, boolean contested) {
        this.level = level;
        this.cell = cell;
        this.from = from;
        this.to = to;
        this.contested = contested;
    }

    public ServerLevel level() { return level; }
    /** The cell, packed; see {@link #cellX()} and {@link #cellZ()}. */
    public long cell() { return cell; }
    public int cellX() { return CellPos.x(cell); }
    public int cellZ() { return CellPos.z(cell); }
    /** The faction that controlled it before, or null. */
    @Nullable public String from() { return from; }
    /** The faction that controls it now, or null. A contested cell keeps its last controller. */
    @Nullable public String to() { return to; }
    public boolean contested() { return contested; }
}
