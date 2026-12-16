package com.example.worldwright.api;

import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.faction.Pledges;
import com.example.worldwright.territory.Cell;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * What other mods may use. Kept small and stable: plain types only (ids as strings), so a mod can also call it by
 * name at runtime without building against Worldwright. Everything here is server-side; on a client level, or in a
 * dimension where territory is off, reads give "nothing" and actions refuse.
 *
 * Changes are announced with {@link CellControlChangedEvent} and {@link AnchorStateChangedEvent} on the NeoForge bus.
 */
public final class WorldwrightApi {
    private WorldwrightApi() {}

    // ------------------------------------------------------------------ read

    /** The id of the faction that controls the cell at {@code pos}, or null. A contested cell keeps its last controller. */
    @Nullable
    public static String owner(Level level, BlockPos pos) {
        ServerLevel server = territory(level);
        if (server == null) return null;
        Cell cell = TerritoryData.get(server).cellAt(pos);
        Faction owner = cell == null ? null : FactionRegistry.get(server.getServer()).byIndex(cell.controller());
        return owner == null ? null : owner.id();
    }

    public static boolean contested(Level level, BlockPos pos) {
        ServerLevel server = territory(level);
        if (server == null) return false;
        Cell cell = TerritoryData.get(server).cellAt(pos);
        return cell != null && cell.contested();
    }

    /** A faction's influence (0 to 100) in the cell at {@code pos}. */
    public static float influence(Level level, BlockPos pos, String faction) {
        ServerLevel server = territory(level);
        Faction found = server == null ? null : FactionRegistry.get(server.getServer()).get(faction);
        if (found == null) return 0;
        Cell cell = TerritoryData.get(server).cellAt(pos);
        return cell == null ? 0 : cell.influence(found.index());
    }

    /** The ids of a faction's anchors in this dimension. */
    public static List<String> anchorsOf(Level level, String faction) {
        List<String> ids = new ArrayList<>();
        ServerLevel server = territory(level);
        if (server == null) return ids;
        for (Anchor anchor : TerritoryData.get(server).anchors()) if (faction.equals(anchor.owner())) ids.add(anchor.id());
        return ids;
    }

    /** The id of the nearest anchor within {@code maxDistance} blocks, or null. */
    @Nullable
    public static String nearestAnchor(Level level, BlockPos pos, double maxDistance) {
        ServerLevel server = territory(level);
        Anchor anchor = server == null ? null : TerritoryData.get(server).nearestAnchor(pos, maxDistance);
        return anchor == null ? null : anchor.id();
    }

    /** The faction a player sides with (/ww pledge), or null. */
    @Nullable
    public static String pledgeOf(Player player) {
        Faction faction = Pledges.of(player);
        return faction == null ? null : faction.id();
    }

    public static boolean factionExists(Level level, String faction) {
        return level.getServer() != null && FactionRegistry.get(level.getServer()).get(faction) != null;
    }

    // ------------------------------------------------------------------ act

    /**
     * Raises (or with a negative amount lowers) a faction's influence in the cell at {@code pos}, kept between 0 and
     * 100. Like any influence it fades each pass unless an anchor holds it up; control follows on the next pass.
     *
     * @return null if done, otherwise why not
     */
    @Nullable
    public static String addInfluence(Level level, BlockPos pos, String faction, float amount) {
        ServerLevel server = territory(level);
        if (server == null) return "Territory is off here";
        Faction found = FactionRegistry.get(server.getServer()).get(faction);
        if (found == null) return "No faction called " + faction;
        TerritoryData data = TerritoryData.get(server);
        long cell = data.cellOf(pos);
        Cell before = data.cell(cell);
        float now = before == null ? 0 : before.influence(found.index());
        data.setInfluence(cell, found.index(), Math.max(0, Math.min(100, now + amount)));
        return null;
    }

    /** @param faction the raiding faction, if any. @return null if done, otherwise why not */
    @Nullable
    public static String raid(Level level, String anchor, @Nullable String faction, String cause) {
        return act(level, anchor, faction, false, (server, target, by) -> Conflicts.raid(server, target, by, cause));
    }

    @Nullable
    public static String capture(Level level, String anchor, String faction, String cause) {
        return act(level, anchor, faction, true, (server, target, by) -> Conflicts.capture(server, target, by, cause));
    }

    @Nullable
    public static String raze(Level level, String anchor, @Nullable String faction, String cause) {
        return act(level, anchor, faction, false, (server, target, by) -> Conflicts.raze(server, target, by, cause));
    }

    @Nullable
    public static String reclaim(Level level, String anchor, String faction, String cause) {
        return act(level, anchor, faction, true, (server, target, by) -> Conflicts.reclaim(server, target, by, cause));
    }

    // ------------------------------------------------------------------ helpers

    private interface Action {
        void run(ServerLevel level, Anchor anchor, @Nullable Faction by) throws Conflicts.ConflictException;
    }

    @Nullable
    private static String act(Level level, String anchorId, @Nullable String factionId, boolean needsFaction, Action action) {
        ServerLevel server = territory(level);
        if (server == null) return "Territory is off here";
        Anchor anchor = TerritoryData.get(server).anchor(anchorId);
        if (anchor == null) return "No anchor called " + anchorId;
        Faction by = factionId == null ? null : FactionRegistry.get(server.getServer()).get(factionId);
        if (factionId != null && by == null) return "No faction called " + factionId;
        if (needsFaction && by == null) return "A faction is needed";
        try {
            action.run(server, anchor, by);
            return null;
        } catch (Conflicts.ConflictException e) {
            return e.getMessage();
        }
    }

    @Nullable
    private static ServerLevel territory(Level level) {
        return level instanceof ServerLevel server && Simulation.enabledIn(server) ? server : null;
    }
}
