package com.example.worldwright.expansion;

import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Cell;
import com.example.worldwright.territory.CellPos;
import com.example.worldwright.territory.SimRules;
import com.example.worldwright.territory.TerritoryData;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Where a faction would put a new camp. It looks at the unowned cells next to its land, leaves out the ones that
 * don't fit, and scores the rest.
 */
public final class Sites {
    /** Points for a cell the faction's influence already reaches, at the claim threshold or more. */
    static final double REACH = 40;
    /** Points for a cell next to one the faction owns. */
    static final double NEXT_TO_LAND = 20;
    /** Points for a liked biome. */
    static final double LIKED = 30;
    /** Most points for temper: toward the enemy for an aggressive faction, away for a cautious one. */
    static final double TEMPER = 30;
    /** Beyond this many blocks, an enemy is as far as it gets, for temper. */
    static final double TEMPER_REACH = 1024;
    /** Points lost per block the ground rises or falls across the spot. */
    static final double SLOPE = 2;
    /** How far from the middle of a cell the other spots tried are. */
    private static final int STEP = 16;

    /**
     * One place a camp could go, and how it scored.
     *
     * @param avoided whether it's in a biome the faction avoids: such places come after all the others
     */
    public record Site(BlockPos pos, long cell, double score, boolean avoided, String biome) {}

    private Sites() {}

    /** The best place for a new camp of {@code faction}, or null if there is none. */
    public static Site best(ServerLevel level, Faction faction, Land land) {
        List<Site> sites = rank(level, faction, land);
        return sites.isEmpty() ? null : sites.getFirst();
    }

    /** Every place a new camp of {@code faction} could go, best first. */
    public static List<Site> rank(ServerLevel level, Faction faction, Land land) {
        TerritoryData data = TerritoryData.get(level);
        FactionRegistry registry = FactionRegistry.get(level.getServer());
        FactionSettings settings = FactionSettingsFiles.of(faction.id());
        ExpansionRules rules = ExpansionRules.current();
        float threshold = SimRules.current().claimThreshold();
        int size = data.cellChunks() * 16;

        List<BlockPos> own = new ArrayList<>(), enemies = new ArrayList<>(), all = new ArrayList<>();
        for (Anchor anchor : data.anchors()) {
            all.add(anchor.pos());
            if (anchor.state() == AnchorState.RUINED || anchor.owner() == null) continue;
            if (anchor.owner().equals(faction.id())) {
                own.add(anchor.pos());
            } else {
                Faction other = registry.get(anchor.owner());
                if (other != null && faction.isEnemyOf(other)) enemies.add(anchor.pos());
            }
        }
        if (own.isEmpty()) return List.of();
        List<BlockPos> homes = Homes.get(level.getServer()).in(level.dimension());
        BlockPos spawn = level.getSharedSpawnPos();

        // Cells the faction owns or reaches, and the cells around them; the unowned ones are looked at below.
        LongSet candidates = new LongLinkedOpenHashSet();
        for (Long2ObjectMap.Entry<Cell> entry : data.cells().long2ObjectEntrySet()) {
            Cell cell = entry.getValue();
            if (cell.controller() != faction.index() && cell.influence(faction.index()) <= 0) continue;
            int x = CellPos.x(entry.getLongKey()), z = CellPos.z(entry.getLongKey());
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++) candidates.add(CellPos.pack(x + dx, z + dz));
        }

        List<Site> sites = new ArrayList<>();
        for (long packed : candidates) {
            Cell cell = data.cell(packed);
            if (cell != null && (cell.controller() != Cell.NOBODY || cell.contested())) continue;
            int cx = CellPos.x(packed), cz = CellPos.z(packed);
            BlockPos spot = spot(land, cx * size + size / 2, cz * size + size / 2, rules);
            if (spot == null) continue;
            if (near(all, spot, rules.anchorMinDistance()) || near(homes, spot, rules.homeDistance())
                    || horizontal(spawn, spot) < rules.spawnDistance()) continue;

            double score = 0;
            float influence = cell == null ? 0 : cell.influence(faction.index());
            score += REACH * Math.min(1, influence / threshold);
            if (nextToLand(data, cx, cz, faction.index())) score += NEXT_TO_LAND;
            Holder<Biome> biome = land.biome(spot.getX(), spot.getZ());
            if (settings.likes(biome)) score += LIKED;
            if (!enemies.isEmpty() && settings.temper() != Temper.STEADY) {
                double far = Math.min(1, nearest(enemies, spot) / TEMPER_REACH);
                score += TEMPER * (settings.temper() == Temper.AGGRESSIVE ? 1 - far : far);
            }
            score -= SLOPE * slope(land, spot.getX(), spot.getZ());
            String name = biome.unwrapKey().map(key -> key.location().toString()).orElse("?");
            sites.add(new Site(spot, packed, score, settings.avoids(biome), name));
        }
        // Avoided biomes last; then the best score; then, on a tie, nearest to the faction's own land.
        sites.sort(Comparator.comparing(Site::avoided).thenComparing(Comparator.comparingDouble(Site::score).reversed())
                .thenComparingDouble(site -> nearest(own, site.pos())));
        return sites;
    }

    /** The middle of the cell, or else a spot 16 blocks off it, that is dry and flat enough. Null if none is. */
    static BlockPos spot(Land land, int x, int z, ExpansionRules rules) {
        int[][] tries = {{0, 0}, {STEP, 0}, {-STEP, 0}, {0, STEP}, {0, -STEP}};
        for (int[] offset : tries) {
            int sx = x + offset[0], sz = z + offset[1];
            if (land.water(sx, sz) || slope(land, sx, sz) > rules.maxSlope()) continue;
            return new BlockPos(sx, land.surface(sx, sz), sz);
        }
        return null;
    }

    /** How much the ground rises or falls across 16 blocks each way of a spot. Water counts as very steep. */
    static int slope(Land land, int x, int z) {
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        int[][] around = {{0, 0}, {STEP, 0}, {-STEP, 0}, {0, STEP}, {0, -STEP}};
        for (int[] offset : around) {
            if (land.water(x + offset[0], z + offset[1])) return 1000;
            int y = land.surface(x + offset[0], z + offset[1]);
            low = Math.min(low, y);
            high = Math.max(high, y);
        }
        return high - low;
    }

    private static boolean nextToLand(TerritoryData data, int x, int z, int faction) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Cell cell = data.cell(CellPos.pack(x + dx, z + dz));
                if ((dx != 0 || dz != 0) && cell != null && cell.controller() == faction && !cell.contested()) return true;
            }
        }
        return false;
    }

    private static boolean near(List<BlockPos> places, BlockPos spot, double distance) {
        for (BlockPos place : places) if (horizontal(place, spot) < distance) return true;
        return false;
    }

    private static double nearest(List<BlockPos> places, BlockPos spot) {
        double best = Double.MAX_VALUE;
        for (BlockPos place : places) best = Math.min(best, horizontal(place, spot));
        return best;
    }

    static double horizontal(BlockPos a, BlockPos b) {
        return Mth.length(a.getX() - b.getX(), a.getZ() - b.getZ());
    }
}
