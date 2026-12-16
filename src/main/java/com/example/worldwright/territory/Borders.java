package com.example.worldwright.territory;

import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.network.CellsPayload;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Where borders are, shared by the server (titles, what to send) and the client (the overlay). No client classes here.
 */
public final class Borders {
    private Borders() {}

    /** Which side of a cell an edge runs along. */
    public enum Side { NORTH, SOUTH, WEST, EAST }

    /** One stretch of border: the side of a grid cell where its owner meets different land, drawn in the owner's color. */
    public record Edge(int gx, int gz, Side side, int color) {}

    /** What a player is standing in, for telling when they cross into other land: a faction index, NOBODY or CONTESTED. */
    public static int key(@Nullable Cell cell) {
        if (cell == null) return CellsPayload.NOBODY;
        if (cell.contested()) return CellsPayload.CONTESTED;
        return cell.controller() == Cell.NOBODY ? CellsPayload.NOBODY : cell.controller();
    }

    /** The cells around {@code center}, as sent to a client. */
    public static CellsPayload around(TerritoryData data, FactionRegistry registry, long center) {
        int cx = CellPos.x(center), cz = CellPos.z(center), n = CellsPayload.SIZE;
        int[] owners = new int[n * n], colors = new int[n * n];
        for (int gz = 0; gz < n; gz++) {
            for (int gx = 0; gx < n; gx++) {
                Cell cell = data.cell(CellPos.pack(cx + gx - CellsPayload.REACH, cz + gz - CellsPayload.REACH));
                int key = key(cell);
                Faction owner = key >= 0 ? registry.byIndex(key) : null;
                if (key >= 0 && owner == null) key = CellsPayload.NOBODY; // a faction that was just removed
                owners[gz * n + gx] = key;
                colors[gz * n + gx] = key == CellsPayload.CONTESTED ? CellsPayload.CONTESTED_COLOR : owner == null ? 0 : owner.color();
            }
        }
        return new CellsPayload(cx, cz, data.cellChunks() * 16, owners, colors);
    }

    /**
     * Every side of a claimed or contested cell that meets different land. Unclaimed land draws nothing, and sides on
     * the edge of the grid are left out because what lies past them isn't known.
     */
    public static List<Edge> edges(CellsPayload cells) {
        List<Edge> edges = new ArrayList<>();
        if (cells.isOff()) return edges;
        for (int gz = 0; gz < CellsPayload.SIZE; gz++) {
            for (int gx = 0; gx < CellsPayload.SIZE; gx++) {
                int owner = cells.owner(gx, gz);
                if (owner == CellsPayload.NOBODY) continue;
                int color = cells.color(gx, gz);
                if (gz > 0 && cells.owner(gx, gz - 1) != owner) edges.add(new Edge(gx, gz, Side.NORTH, color));
                if (gz < CellsPayload.SIZE - 1 && cells.owner(gx, gz + 1) != owner) edges.add(new Edge(gx, gz, Side.SOUTH, color));
                if (gx > 0 && cells.owner(gx - 1, gz) != owner) edges.add(new Edge(gx, gz, Side.WEST, color));
                if (gx < CellsPayload.SIZE - 1 && cells.owner(gx + 1, gz) != owner) edges.add(new Edge(gx, gz, Side.EAST, color));
            }
        }
        return edges;
    }

    /** The title for entering a cell: the owner's name, "Contested: A vs B", or "Wilderness". */
    public static Component title(@Nullable Cell cell, FactionRegistry registry) {
        int key = key(cell);
        if (key == CellsPayload.CONTESTED) {
            // The two strongest factions here, strongest first.
            int first = -1, second = -1;
            for (int i = 0; i < cell.size(); i++) {
                if (first < 0 || cell.influenceAt(i) > cell.influenceAt(first)) { second = first; first = i; }
                else if (second < 0 || cell.influenceAt(i) > cell.influenceAt(second)) second = i;
            }
            Faction a = first < 0 ? null : registry.byIndex(cell.factionAt(first));
            Faction b = second < 0 ? null : registry.byIndex(cell.factionAt(second));
            var text = Component.literal("Contested").withStyle(ChatFormatting.WHITE);
            if (a != null && b != null) text.append(": ").append(a.displayName()).append(" vs ").append(b.displayName());
            return text;
        }
        Faction owner = key >= 0 ? registry.byIndex(key) : null;
        return owner != null ? owner.displayName() : Component.literal("Wilderness").withStyle(ChatFormatting.GRAY);
    }
}
