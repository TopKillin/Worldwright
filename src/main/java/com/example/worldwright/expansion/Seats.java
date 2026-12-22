package com.example.worldwright.expansion;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorCores;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Cell;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.Territories;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * Seats: where each faction starts. Every faction gets one village-tier paper anchor in the first dimension it lives
 * in (the Overworld unless its settings file says otherwise), its headquarters, when the world is created or, for a faction added later, when the server first sees it. A faction that
 * already holds land when seats come to its world needs none.
 * <p>
 * Places are looked for on rings around the world spawn (scaled to the dimension, so an eighth of it in the Nether),
 * without generating land. Biome taste counts most; then
 * flat ground, then being nearer the spawn. Seats keep {@code seat_distance} from each other.
 * <p>
 * Where the world made buildings for factions (structures in the {@code worldwright:faction_seats} tag: End cities),
 * a seat goes beside the nearest free one instead, and gets only its core.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class Seats {
    /** Points for a liked biome: more than everything else together, so taste comes first. */
    static final double LIKED = 60;
    /** Most points lost for being far from the spawn, at the edge of the seat range. */
    static final double FAR = 10;
    /** Rings of places tried, and places on each ring. */
    static final int RINGS = 7, PER_RING = 12;

    /** One place a seat could go, and how it scored. */
    public record Site(BlockPos pos, double score, boolean avoided, String biome) {}

    private Seats() {}

    // ------------------------------------------------------------------ when

    @SubscribeEvent
    static void started(ServerStartedEvent event) {
        // Before anyone joins, so every seat at once.
        if (event.getServer().overworld() != null) seatAll(event.getServer(), GeneratedLand::new, Integer.MAX_VALUE);
    }

    /** Factions added while the server runs (by command, or from Mobwright) get theirs within a second. */
    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.overworld() == null || server.getTickCount() % 20 != 5) return;
        // One seat a second at most: finding one reads a lot of land, and players are about.
        seatAll(server, GeneratedLand::new, 1);
    }

    /** Founds the seat of every faction that is due one. Returns the seats founded. */
    public static List<Anchor> seatAll(MinecraftServer server) {
        return seatAll(server, GeneratedLand::new, Integer.MAX_VALUE);
    }

    /** The same, on the land {@code lands} gives for each dimension, looking for at most {@code max} seats. */
    static List<Anchor> seatAll(MinecraftServer server, Function<ServerLevel, Land> lands, int max) {
        ExpansionRules rules = ExpansionRules.current();
        if (!rules.enabled() || !rules.seats()) return List.of();
        SeatData seats = SeatData.get(server);
        FactionRegistry registry = FactionRegistry.get(server);
        if (!seats.started()) {
            // The first time in this world: factions that already hold land, or held it once, need no seat.
            for (Faction faction : registry.all()) {
                if (faction.isFallen() || Territories.anchorCount(server, faction) > 0) seats.setDone(faction.id(), "");
            }
            seats.setStarted();
        }
        List<Anchor> founded = new ArrayList<>();
        int searches = 0;
        long now = server.overworld().getGameTime();
        for (Faction faction : List.copyOf(registry.all())) {
            if (seats.done(faction.id())) continue;
            FactionSettings settings = FactionSettingsFiles.of(faction.id());
            // Land gained some other way (a player's core, a command) is enough.
            if (faction.isFallen() || Territories.anchorCount(server, faction) > 0 || !settings.seat()) {
                seats.setDone(faction.id(), "");
                continue;
            }
            // A dimension this server doesn't have (a mod taken out), or one with territory off, waits.
            ServerLevel level = server.getLevel(settings.seatDimension());
            if (level == null || !Simulation.enabledIn(level)) continue;
            long tried = seats.lastTry(faction.id());
            if (tried >= 0 && now - tried < rules.turnTicks()) continue;
            if (searches++ >= max) break;
            Anchor seat = found(level, faction, lands.apply(level));
            if (seat != null) founded.add(seat);
        }
        return founded;
    }

    /**
     * Founds the faction's seat at the best place, now, and records it. Null if there is no place; then it is tried
     * again after an expansion turn's time.
     */
    @Nullable
    public static Anchor found(ServerLevel level, Faction faction, Land land) {
        ExpansionRules rules = ExpansionRules.current();
        SeatData seats = SeatData.get(level.getServer());
        Anchor beside = foundBesideStructure(level, faction, land);
        if (beside != null) return beside;
        List<Site> sites = rank(level, faction, land, 5);
        for (Site site : sites) {
            try {
                Anchor seat = Conflicts.found(level, site.pos(), "Seat of " + faction.name(), faction, AnchorTier.VILLAGE, false, Expansion.CAUSE);
                TerritoryData data = TerritoryData.get(level);
                data.setPaper(seat, true);
                data.setStrength(seat, rules.seatStrength());
                seats.setDone(faction.id(), seat.id());
                WorldwrightMod.LOGGER.info("Founded the seat of {} at {}", faction.id(), seat.pos().toShortString());
                return seat;
            } catch (Conflicts.ConflictException e) {
                // Taken since it was scored; try the next.
            }
        }
        seats.setLastTry(faction.id(), level.getGameTime());
        WorldwrightMod.LOGGER.warn("Found no place for the seat of {}; will try again later", faction.id());
        return null;
    }

    /**
     * Founds the faction's seat beside the nearest free building the world made for it (an End city), if there is one:
     * a bare anchor, which gets only its core, so the building stays as the world made it. Null if there is none.
     */
    @Nullable
    static Anchor foundBesideStructure(ServerLevel level, Faction faction, Land land) {
        ExpansionRules rules = ExpansionRules.current();
        for (BlockPos spot : besideStructures(level, land)) {
            try {
                Anchor seat = Conflicts.found(level, spot, "Seat of " + faction.name(), faction, AnchorTier.VILLAGE, true, Expansion.CAUSE);
                TerritoryData data = TerritoryData.get(level);
                data.setBare(seat, true);
                data.setPaper(seat, true);
                data.setStrength(seat, rules.seatStrength());
                SeatData.get(level.getServer()).setDone(faction.id(), seat.id());
                // Its core goes in now if its chunk is loaded, else when it loads.
                AnchorCores.buildCore(level, seat);
                WorldwrightMod.LOGGER.info("Founded the seat of {} beside a structure at {}", faction.id(), seat.pos().toShortString());
                return seat;
            } catch (Conflicts.ConflictException e) {
                // Taken since it was looked at; try the next.
            }
        }
        return null;
    }

    /** How many searches for seat structures, spread around a ring, and how far each looks, in chunks. */
    static final int STRUCTURE_SEARCHES = 12, STRUCTURE_CHUNKS = 32;

    /**
     * A spot for a seat's core beside each free seat structure near the ring where seats go, nearest the middle first.
     * Free: away from other anchors, seats, homes and the spawn, out of the End's middle and on nobody's land.
     */
    public static List<BlockPos> besideStructures(ServerLevel level, Land land) {
        ExpansionRules rules = ExpansionRules.current();
        BlockPos center = center(level);
        double radius = (level.dimension() == Level.END ? Sites.END_CLEAR : Math.max(rules.spawnDistance(), 64)) + 512;
        List<BoundingBox> boxes = new ArrayList<>();
        for (int i = 0; i < STRUCTURE_SEARCHES; i++) {
            double angle = 2 * Math.PI * i / STRUCTURE_SEARCHES;
            BoundingBox box = land.seatStructure(center.getX() + (int) Math.round(Math.cos(angle) * radius),
                    center.getZ() + (int) Math.round(Math.sin(angle) * radius), STRUCTURE_CHUNKS);
            if (box != null && !boxes.contains(box)) boxes.add(box);
        }
        boxes.sort(Comparator.comparingDouble(box -> Sites.horizontal(center, box.getCenter())));

        TerritoryData data = TerritoryData.get(level);
        SeatData seats = SeatData.get(level.getServer());
        List<BlockPos> anchors = new ArrayList<>(), otherSeats = new ArrayList<>();
        for (Anchor anchor : data.anchors()) {
            anchors.add(anchor.pos());
            if (anchor.state() != AnchorState.RUINED && anchor.owner() != null && anchor.id().equals(seats.seat(anchor.owner())))
                otherSeats.add(anchor.pos());
        }
        List<BlockPos> homes = Homes.get(level.getServer()).in(level.dimension());
        List<BlockPos> spots = new ArrayList<>();
        for (BoundingBox box : boxes) {
            BlockPos spot = beside(land, box, level.getMinBuildHeight());
            if (spot == null || Sites.keptClear(level, spot)) continue;
            if (near(anchors, spot, rules.anchorMinDistance()) || near(otherSeats, spot, rules.seatDistance())
                    || near(homes, spot, rules.homeDistance()) || Sites.horizontal(center, spot) < rules.spawnDistance()) continue;
            Cell cell = data.cellAt(spot);
            if (cell != null && (cell.controller() != Cell.NOBODY || cell.contested())) continue;
            spots.add(spot);
        }
        return spots;
    }

    /** Gaps tried between a structure's bounds and the core beside it. */
    private static final int[] GAPS = {3, 6, 10};

    /**
     * A spot just outside the structure's bounds on firm, level ground (not over the void or in water), nearest its
     * middle. Null if there is none.
     */
    @Nullable
    static BlockPos beside(Land land, BoundingBox box, int bottom) {
        BlockPos middle = box.getCenter();
        for (int gap : GAPS) {
            BlockPos best = null;
            double bestDistance = Double.MAX_VALUE;
            int minX = box.minX() - gap, maxX = box.maxX() + gap, minZ = box.minZ() - gap, maxZ = box.maxZ() + gap;
            List<int[]> around = new ArrayList<>();
            for (int x = minX; x <= maxX; x += 2) { around.add(new int[]{x, minZ}); around.add(new int[]{x, maxZ}); }
            for (int z = minZ; z <= maxZ; z += 2) { around.add(new int[]{minX, z}); around.add(new int[]{maxX, z}); }
            for (int[] at : around) {
                if (!firm(land, at[0], at[1], bottom)) continue;
                double distance = Mth.length(at[0] - middle.getX(), at[1] - middle.getZ());
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = new BlockPos(at[0], land.surface(at[0], at[1]), at[1]);
                }
            }
            if (best != null) return best;
        }
        return null;
    }

    /** Ground under the spot and two blocks each way, none of it void or water, rising or falling 2 blocks at most. */
    private static boolean firm(Land land, int x, int z, int bottom) {
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        int[][] around = {{0, 0}, {2, 0}, {-2, 0}, {0, 2}, {0, -2}};
        for (int[] offset : around) {
            int sx = x + offset[0], sz = z + offset[1];
            if (land.water(sx, sz)) return false;
            int y = land.surface(sx, sz);
            if (y <= bottom + 1) return false;
            low = Math.min(low, y);
            high = Math.max(high, y);
        }
        return high - low <= 2;
    }

    // ------------------------------------------------------------------ where

    /** Every place the faction's seat could go, best first. Slow on real land: it reads the ground at every place. */
    public static List<Site> rank(ServerLevel level, Faction faction, Land land) {
        return rank(level, faction, land, Integer.MAX_VALUE);
    }

    /**
     * The best {@code limit} places for the faction's seat, best first. Places are looked at closely (their ground,
     * which is slow to read) in order of what they could score from their biome and distance alone, and the search stops
     * once no place left could make the list.
     */
    public static List<Site> rank(ServerLevel level, Faction faction, Land land, int limit) {
        ExpansionRules rules = ExpansionRules.current();
        FactionSettings settings = FactionSettingsFiles.of(faction.id());
        TerritoryData data = TerritoryData.get(level);
        SeatData seats = SeatData.get(level.getServer());
        BlockPos spawn = center(level);

        List<BlockPos> anchors = new ArrayList<>(), otherSeats = new ArrayList<>();
        for (Anchor anchor : data.anchors()) {
            anchors.add(anchor.pos());
            if (anchor.state() != AnchorState.RUINED && anchor.owner() != null && anchor.id().equals(seats.seat(anchor.owner())))
                otherSeats.add(anchor.pos());
        }
        List<BlockPos> homes = Homes.get(level.getServer()).in(level.dimension());
        double inner = Math.max(rules.spawnDistance(), 64), outer = Math.max(inner, rules.seatRange());
        if (level.dimension() == Level.END) {
            // Rings out among the outer islands, past the clear middle.
            outer = Sites.END_CLEAR + outer;
            inner = Sites.END_CLEAR + 64;
        }

        // What each place could score at best, from its biome and distance, without reading its ground.
        List<Candidate> candidates = new ArrayList<>();
        for (int ring = 0; ring < RINGS; ring++) {
            double radius = RINGS == 1 ? inner : inner + (outer - inner) * ring / (RINGS - 1);
            for (int i = 0; i < PER_RING; i++) {
                // Each ring is turned half a step from the one before, so the places don't line up.
                double angle = 2 * Math.PI * (i + (ring % 2) * 0.5) / PER_RING;
                int x = spawn.getX() + (int) Math.round(Math.cos(angle) * radius);
                int z = spawn.getZ() + (int) Math.round(Math.sin(angle) * radius);
                Holder<Biome> rough = land.roughBiome(x, z);
                double bound = (settings.likes(rough) ? LIKED : 0) - far(spawn, x, z, inner, outer);
                candidates.add(new Candidate(x, z, bound, settings.avoids(rough)));
            }
        }
        candidates.sort(Comparator.comparing(Candidate::avoided).thenComparing(Comparator.comparingDouble(Candidate::bound).reversed()));

        Comparator<Site> best = Comparator.comparing(Site::avoided).thenComparing(Comparator.comparingDouble(Site::score).reversed())
                .thenComparingDouble(site -> Sites.horizontal(spawn, site.pos()));
        List<Site> sites = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (sites.size() >= limit) {
                Site last = sites.get(limit - 1);
                // Sorted, so no place after this one could beat the last on the list either.
                if (candidate.avoided() && !last.avoided() || candidate.avoided() == last.avoided() && candidate.bound() < last.score()) break;
            }
            BlockPos spot = Sites.spot(land, candidate.x(), candidate.z(), rules);
            if (spot == null) continue;
            if (near(anchors, spot, rules.anchorMinDistance()) || near(otherSeats, spot, rules.seatDistance())
                    || near(homes, spot, rules.homeDistance()) || Sites.horizontal(spawn, spot) < rules.spawnDistance()
                    || Sites.keptClear(level, spot)) continue;
            Cell cell = data.cellAt(spot);
            if (cell != null && (cell.controller() != Cell.NOBODY || cell.contested())) continue;

            Holder<Biome> biome = land.biome(spot.getX(), spot.getZ());
            double score = (settings.likes(biome) ? LIKED : 0) - Sites.SLOPE * Sites.slope(land, spot.getX(), spot.getZ())
                    - far(spawn, spot.getX(), spot.getZ(), inner, outer);
            String name = biome.unwrapKey().map(key -> key.location().toString()).orElse("?");
            sites.add(new Site(spot, score, settings.avoids(biome), name));
            sites.sort(best);
        }
        return sites.size() > limit ? List.copyOf(sites.subList(0, limit)) : sites;
    }

    /**
     * Where seats are looked for around: the world spawn, scaled to the dimension, so in the Nether it is under the
     * Overworld's spawn as a portal would lead there. In the End, its middle.
     */
    public static BlockPos center(ServerLevel level) {
        BlockPos spawn = level.getSharedSpawnPos();
        // The End's islands lie in rings around its middle.
        if (level.dimension() == Level.END) return new BlockPos(0, spawn.getY(), 0);
        double scale = level.dimensionType().coordinateScale();
        if (scale == 1) return spawn;
        return new BlockPos((int) Math.floor(spawn.getX() / scale), spawn.getY(), (int) Math.floor(spawn.getZ() / scale));
    }

    /** A place to look at, and the most it could score. */
    private record Candidate(int x, int z, double bound, boolean avoided) {}

    /** Points lost for being out from the spawn: none at the inner ring, {@link #FAR} at the outer. */
    private static double far(BlockPos spawn, int x, int z, double inner, double outer) {
        if (outer <= inner) return 0;
        double distance = Mth.length(x - spawn.getX(), z - spawn.getZ());
        return FAR * Mth.clamp((distance - inner) / (outer - inner), 0, 1);
    }

    private static boolean near(List<BlockPos> places, BlockPos spot, double distance) {
        for (BlockPos place : places) if (Sites.horizontal(place, spot) < distance) return true;
        return false;
    }
}
