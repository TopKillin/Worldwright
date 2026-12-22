package com.example.worldwright.expansion;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Cell;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Factions whose settings file says {@code "follows_portals": true} follow players who go through a portal in their
 * land: they get a lead where the players came out, and their next expansion turn there founds a camp near it, paid
 * for by their anchors on the side the players left. From then on they live in that dimension too.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class PortalFollowing {
    /** Where each player stood just before going through a portal. */
    private static final Map<UUID, Departure> LEAVING = new ConcurrentHashMap<>();

    private record Departure(ResourceKey<Level> from, BlockPos pos) {}

    private PortalFollowing() {}

    @SubscribeEvent
    static void travelling(EntityTravelToDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player)
            LEAVING.put(player.getUUID(), new Departure(player.level().dimension(), player.blockPosition()));
    }

    @SubscribeEvent
    static void arrived(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Departure departure = LEAVING.remove(player.getUUID());
        if (departure == null || departure.from() != event.getFrom()) return;
        follow(player.server, departure.from(), departure.pos(), event.getTo(), player.blockPosition());
    }

    @SubscribeEvent
    static void stopped(ServerStoppedEvent event) {
        LEAVING.clear();
    }

    /**
     * Players went from {@code departure} in one dimension to {@code arrival} in another. The faction that follows
     * portals, holds the land they left from and doesn't hold anchors where they went gets a lead there. Only the
     * faction holding the land they left from follows.
     *
     * @return the faction that followed, or null if none did
     */
    @Nullable
    public static Faction follow(MinecraftServer server, ResourceKey<Level> from, BlockPos departure,
                                       ResourceKey<Level> to, BlockPos arrival) {
        ServerLevel fromLevel = server.getLevel(from), toLevel = server.getLevel(to);
        if (fromLevel == null || toLevel == null || from == to) return null;
        Cell cell = TerritoryData.get(fromLevel).cellAt(departure);
        if (cell == null || cell.contested() || cell.controller() == Cell.NOBODY) return null;
        Faction owner = FactionRegistry.get(server).byIndex(cell.controller());
        if (owner == null || owner.isFallen()) return null;
        FactionSettings settings = FactionSettingsFiles.of(owner.id());
        FollowData follows = FollowData.get(server);
        if (!settings.followsPortals() || !settings.expands()) return null;
        // It follows from where it lives, not from a dimension it only passed through.
        if (!settings.livesIn(from) && !follows.follows(owner.id(), from)) return null;
        // Where it lives already, or holds land already, it expands the usual way.
        if (settings.livesIn(to) || holdsAnchors(toLevel, owner)) return null;
        // Nothing settles in the End's middle, where its portal leads, or in an End whose dragon still lives.
        if (Sites.keptClear(toLevel, arrival) || DragonWait.waits(toLevel)) return null;
        follows.setLead(owner.id(), to, new FollowData.Lead(from, arrival.immutable()));
        WorldwrightMod.LOGGER.info("{} follows players into {} (lead at {})", owner.id(), to.location(), arrival.toShortString());
        return owner;
    }

    /** Whether the faction lives in this dimension: its settings file names it, or it followed players there. */
    public static boolean livesIn(MinecraftServer server, Faction faction, ResourceKey<Level> dimension) {
        return FactionSettingsFiles.of(faction.id()).livesIn(dimension) || FollowData.get(server).follows(faction.id(), dimension);
    }

    /** How near to where the players came out the camp goes, at least and at most. */
    static final int NEAR = 48, FAR = 192;
    private static final int RINGS = 4, PER_RING = 12;

    /**
     * The faction's first camp in a dimension it followed players into, near where they came out, paid for by its
     * anchors where they left from. Called from its expansion turn there.
     */
    static Expansion.Outcome foundCamp(ServerLevel level, Faction faction, FollowData.Lead lead, Land land) {
        MinecraftServer server = level.getServer();
        ExpansionRules rules = ExpansionRules.current();
        ServerLevel from = server.getLevel(lead.from());
        if (from == null) return Expansion.Outcome.nothing(faction, "followed players here from a dimension that is gone");
        Expansion.Standing home = Expansion.standing(from, faction);
        String where = lead.from().location().toString();
        if (home.anchors().isEmpty()) {
            FollowData.get(server).forget(faction.id(), level.dimension());
            return Expansion.Outcome.nothing(faction, "lost its land in " + where + ", so it stops following players here");
        }
        if (home.losing()) return Expansion.Outcome.nothing(faction, "is losing a war in " + where);
        if (home.spare() < rules.foundCost()) {
            return Expansion.Outcome.nothing(faction, "followed players here, but has too little power to spare in " + where
                    + " (" + Math.round(home.spare()) + " of " + Math.round(rules.foundCost()) + ")");
        }
        BlockPos pos = lead.pos();
        for (Sites.Site site : sites(level, faction, land, pos, 5)) {
            try {
                Anchor camp = Conflicts.found(level, site.pos(), Expansion.campName(site.biome()), faction, AnchorTier.CAMP, false, Expansion.CAUSE);
                TerritoryData.get(level).setPaper(camp, true);
                Expansion.pay(TerritoryData.get(from), home.anchors(), rules.foundCost(), rules.keepStrength());
                FollowData.get(server).setLead(faction.id(), level.dimension(), new FollowData.Lead(lead.from(), null));
                BlockPos at = camp.pos();
                return new Expansion.Outcome(faction, Expansion.Kind.FOUND, camp, rules.foundCost(), "followed players through a portal and founded "
                        + camp.name() + " at " + at.getX() + " " + at.getY() + " " + at.getZ());
            } catch (Conflicts.ConflictException e) {
                // Taken since it was scored; try the next.
            }
        }
        return Expansion.Outcome.nothing(faction, "followed players here, but has nowhere to found a camp near " + pos.toShortString());
    }

    /** Places for the camp in rings around where the players came out, best first: flattest, then nearest. */
    static List<Sites.Site> sites(ServerLevel level, Faction faction, Land land, BlockPos lead, int limit) {
        ExpansionRules rules = ExpansionRules.current();
        FactionSettings settings = FactionSettingsFiles.of(faction.id());
        TerritoryData data = TerritoryData.get(level);
        List<BlockPos> anchors = data.anchors().stream().map(Anchor::pos).toList();
        List<BlockPos> homes = Homes.get(level.getServer()).in(level.dimension());
        BlockPos spawn = Seats.center(level);
        List<Sites.Site> sites = new ArrayList<>();
        for (int ring = 0; ring < RINGS; ring++) {
            double radius = NEAR + (FAR - NEAR) * ring / (double) (RINGS - 1);
            for (int i = 0; i < PER_RING; i++) {
                double angle = 2 * Math.PI * (i + (ring % 2) * 0.5) / PER_RING;
                int x = lead.getX() + (int) Math.round(Math.cos(angle) * radius);
                int z = lead.getZ() + (int) Math.round(Math.sin(angle) * radius);
                BlockPos spot = Sites.spot(land, x, z, rules);
                if (spot == null || Sites.keptClear(level, spot)) continue;
                if (anchors.stream().anyMatch(pos -> Sites.horizontal(pos, spot) < rules.anchorMinDistance())
                        || homes.stream().anyMatch(pos -> Sites.horizontal(pos, spot) < rules.homeDistance())
                        || level.dimension() == Level.OVERWORLD && Sites.horizontal(spawn, spot) < rules.spawnDistance()) continue;
                Cell cell = data.cellAt(spot);
                if (cell != null && (cell.controller() != Cell.NOBODY || cell.contested())) continue;
                Holder<Biome> biome = land.biome(spot.getX(), spot.getZ());
                double score = (settings.likes(biome) ? Sites.LIKED : 0) - Sites.SLOPE * Sites.slope(land, spot.getX(), spot.getZ())
                        - Sites.horizontal(lead, spot) / FAR;
                String name = biome.unwrapKey().map(key -> key.location().toString()).orElse("?");
                sites.add(new Sites.Site(spot, data.cellOf(spot), score, settings.avoids(biome), name));
            }
        }
        sites.sort(Comparator.comparing(Sites.Site::avoided).thenComparing(Comparator.comparingDouble(Sites.Site::score).reversed()));
        return sites.size() > limit ? List.copyOf(sites.subList(0, limit)) : sites;
    }

    private static boolean holdsAnchors(ServerLevel level, Faction faction) {
        for (Anchor anchor : TerritoryData.get(level).anchors())
            if (faction.id().equals(anchor.owner()) && anchor.state() != AnchorState.RUINED) return true;
        return false;
    }
}
