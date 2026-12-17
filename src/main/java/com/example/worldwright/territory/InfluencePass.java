package com.example.worldwright.territory;

import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import it.unimi.dsi.fastutil.longs.LongIterator;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * One step of the territory simulation for one dimension. It never needs a chunk to be loaded.
 * <ol>
 *     <li>Anchors whose raided or captured time is over become active again; active anchors grow stronger.</li>
 *     <li>Every owned anchor raises its faction's influence in the cells around it to at least what it projects.
 *         The highest value counts, not the sum, so ten camps in one place are no stronger than one.</li>
 *     <li>All influence fades a little.</li>
 *     <li>Control is worked out again in every cell whose influence changed.</li>
 * </ol>
 */
public final class InfluencePass {
    /** A cell that changed hands, or became or stopped being contested. {@code from}/{@code to} are faction indexes. */
    public record ControlChange(long cell, int from, int to, boolean contested) {}

    /** What a cell's control should be. */
    public record Control(int controller, boolean contested) {}

    private InfluencePass() {}

    /**
     * @param factionIndex the registry index of a faction id, or -1 if no such faction exists
     * @param gameTime     the dimension's game time, for anchor state timers
     */
    public static List<ControlChange> run(TerritoryData data, ToIntFunction<String> factionIndex, long gameTime, SimRules rules) {
        // 1. Anchors
        float gain = 1 / rules.passesPerDay();
        for (Anchor anchor : data.anchors()) {
            if ((anchor.state() == AnchorState.RAIDED || anchor.state() == AnchorState.CAPTURED)
                    && anchor.stateUntil() != Anchor.NONE && gameTime >= anchor.stateUntil()) {
                data.setState(anchor, AnchorState.ACTIVE, Anchor.NONE);
            }
            if (anchor.state() == AnchorState.ACTIVE && anchor.owner() != null && anchor.strength() < anchor.tier().maxStrength) {
                data.setStrength(anchor, anchor.strength() + anchor.tier().gainPerDay * gain);
            }
            // How long it has been full, for upgrades.
            boolean full = anchor.owner() != null && anchor.strength() >= anchor.tier().maxStrength;
            if (!full) data.setFullSince(anchor, Anchor.NONE);
            else if (anchor.fullSince() == Anchor.NONE) data.setFullSince(anchor, gameTime);
        }

        // 2. Projection
        for (Anchor anchor : data.anchors()) {
            if (anchor.owner() == null) continue;
            int faction = factionIndex.applyAsInt(anchor.owner());
            if (faction < 0) continue;
            long center = data.cellOf(anchor.pos());
            int cx = CellPos.x(center), cz = CellPos.z(center), r = anchor.tier().radius;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    float value = projected(anchor, Math.max(Math.abs(dx), Math.abs(dz)));
                    if (value <= 0) continue;
                    long cell = CellPos.pack(cx + dx, cz + dz);
                    Cell existing = data.cell(cell);
                    if (existing == null || existing.influence(faction) < value) data.setInfluence(cell, faction, value);
                }
            }
        }

        // 3. Decay. Positions are copied first, because a cell that empties is removed from the map.
        if (rules.decayPerPass() > 0) {
            for (long pos : data.cells().keySet().toLongArray()) {
                Cell cell = data.cell(pos);
                if (cell == null) continue;
                int[] factions = new int[cell.size()];
                float[] values = new float[cell.size()];
                for (int i = 0; i < factions.length; i++) {
                    factions[i] = cell.factionAt(i);
                    values[i] = cell.influenceAt(i);
                }
                for (int i = 0; i < factions.length; i++) data.setInfluence(pos, factions[i], values[i] - rules.decayPerPass());
            }
        }

        // 4. Control
        List<ControlChange> changes = new ArrayList<>();
        for (LongIterator it = data.changedCells().iterator(); it.hasNext(); ) {
            long pos = it.nextLong();
            Cell cell = data.cell(pos);
            int before = cell == null ? Cell.NOBODY : cell.controller();
            boolean wasContested = cell != null && cell.contested();
            Control control = cell == null ? new Control(Cell.NOBODY, false) : resolve(cell, rules);
            if (control.controller() != before || control.contested() != wasContested) {
                data.setControl(pos, control.controller(), control.contested());
                changes.add(new ControlChange(pos, before, control.controller(), control.contested()));
            }
        }
        data.clearChangedCells();
        return changes;
    }

    /** What an anchor projects into a cell {@code distance} cells away (counted like a king moves in chess). */
    public static float projected(Anchor anchor, int distance) {
        int radius = anchor.tier().radius;
        if (distance > radius) return 0;
        return anchor.strength() * anchor.state().factor * (1 - distance / (radius + 1f));
    }

    /**
     * <ul>
     *     <li>The leader owns the cell when it has at least the claim threshold and is ahead of everyone else by the margin.</li>
     *     <li>When the leader has the threshold but a rival is closer than the margin, the cell is contested.
     *         The last owner stays owner on paper, as long as it still has the lose threshold.</li>
     *     <li>Otherwise the last owner keeps the cell until it drops below the lose threshold (hysteresis),
     *         and then nobody owns it.</li>
     * </ul>
     */
    public static Control resolve(Cell cell, SimRules rules) {
        int leader = Cell.NOBODY;
        float top = 0, second = 0;
        for (int i = 0; i < cell.size(); i++) {
            float value = cell.influenceAt(i);
            if (value > top) {
                second = top;
                top = value;
                leader = cell.factionAt(i);
            } else if (value > second) {
                second = value;
            }
        }
        int owner = cell.controller();
        boolean ownerHolds = owner != Cell.NOBODY && cell.influence(owner) >= rules.loseThreshold();
        if (top >= rules.claimThreshold()) {
            if (top - second >= rules.margin()) return new Control(leader, false);
            return new Control(ownerHolds ? owner : Cell.NOBODY, true);
        }
        return new Control(ownerHolds ? owner : Cell.NOBODY, false);
    }

    /** Rounds to one decimal, for showing influence to players. */
    public static String format(float influence) {
        return String.valueOf(Mth.floor(influence * 10 + 0.5f) / 10f);
    }
}
