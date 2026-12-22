package com.example.worldwright.expansion;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorCores;
import com.example.worldwright.anchor.AnchorNames;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.api.AnchorStateChangedEvent;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.director.Director;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Cell;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The expansion turn. Every few in-game days, each faction with power to spare that isn't losing a war does one of
 * these, the first it can:
 * <ol>
 *     <li>reclaims the nearest ruin within reach of its anchors;</li>
 *     <li>upgrades the anchor that has been at full strength longest (or saves up for it);</li>
 *     <li>founds a paper camp at its best site.</li>
 * </ol>
 * It pays with strength from its anchors, each keeping a little, and holds no more anchors than its power allows.
 * New anchors start as paper: they project influence at once, and get their blocks when their chunks load.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class Expansion {
    /** "cause" in the chronicle for what factions do in an expansion turn. */
    public static final String CAUSE = Chronicle.SIM;

    public enum Kind { RECLAIM, UPGRADE, FOUND }

    /**
     * What one faction did in a turn.
     *
     * @param kind   what it did, or null if it did nothing
     * @param anchor the anchor it reclaimed, upgraded or founded
     * @param note   what happened, or why nothing did, in words for admins
     */
    public record Outcome(Faction faction, @Nullable Kind kind, @Nullable Anchor anchor, float cost, String note) {
        static Outcome nothing(Faction faction, String why) {
            return new Outcome(faction, null, null, 0, why);
        }
    }

    /**
     * Where a faction stands for expansion.
     *
     * @param spare   strength above what each anchor keeps, which it can spend
     * @param maxAnchors the most anchors its power allows
     */
    public record Standing(List<Anchor> anchors, float power, float spare, int maxAnchors, boolean losing,
                           @Nullable Anchor upgrade) {
        public boolean room() { return anchors.size() < maxAnchors; }
    }

    private Expansion() {}

    // ------------------------------------------------------------------ timing

    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.overworld() == null || Simulation.paused() || server.getTickCount() % 20 != 0) return;
        ExpansionRules rules = ExpansionRules.current();
        if (!rules.enabled()) return;
        for (ServerLevel level : server.getAllLevels()) {
            if (!Simulation.enabledIn(level)) continue;
            ExpansionData data = ExpansionData.get(level);
            long now = level.getGameTime();
            // A new world, or a shorter turn in the config, starts counting from now.
            if (data.nextTurn() == ExpansionData.NONE || data.nextTurn() - now > rules.turnTicks()) {
                data.setNextTurn(now + rules.turnTicks());
            } else if (now >= data.nextTurn()) {
                data.setNextTurn(now + rules.turnTicks());
                runTurn(level, new GeneratedLand(level));
            }
        }
    }

    /** Losing an anchor keeps a faction from expanding for a while. */
    @SubscribeEvent
    static void anchorChanged(AnchorStateChangedEvent event) {
        boolean lost = event.type().equals(Chronicle.CAPTURE) || event.type().equals(Chronicle.RAZE);
        if (lost && event.from() != null) ExpansionData.get(event.level()).setLastLoss(event.from(), event.level().getGameTime());
    }

    // ------------------------------------------------------------------ the turn

    /** One turn for every faction in this dimension, now. */
    public static List<Outcome> runTurn(ServerLevel level, Land land) {
        List<Outcome> outcomes = new ArrayList<>();
        for (Faction faction : List.copyOf(FactionRegistry.get(level.getServer()).all())) {
            outcomes.add(turn(level, faction, land));
        }
        return outcomes;
    }

    /** One faction's turn in this dimension: it does the first thing it can, or nothing. */
    public static Outcome turn(ServerLevel level, Faction faction, Land land) {
        ExpansionRules rules = ExpansionRules.current();
        FactionSettings settings = FactionSettingsFiles.of(faction.id());
        if (!settings.expands()) return Outcome.nothing(faction, "doesn't expand (its settings file)");
        FollowData follows = FollowData.get(level.getServer());
        FollowData.Lead lead = follows.lead(faction.id(), level.dimension());
        if (!settings.livesIn(level.dimension()) && lead == null) return Outcome.nothing(faction, "doesn't live in this dimension (its settings file)");
        if (DragonWait.waits(level)) return Outcome.nothing(faction, "waits for the dragon to be killed");
        Standing standing = standing(level, faction);
        if (standing.anchors().isEmpty()) {
            // A faction that followed players here starts with a camp near where they came out, and leaves once it
            // holds nothing here any more.
            if (lead != null && lead.pos() != null && settings.followsPortals()) return PortalFollowing.foundCamp(level, faction, lead, land);
            if (lead != null && !settings.livesIn(level.dimension())) {
                follows.forget(faction.id(), level.dimension());
                return Outcome.nothing(faction, "holds nothing here any more, so it stops following players here");
            }
            return Outcome.nothing(faction, "holds no anchors here");
        }
        if (standing.losing()) return Outcome.nothing(faction, "is losing a war");
        TerritoryData data = TerritoryData.get(level);

        // 1. Reclaim a nearby ruin.
        if (standing.room() && standing.spare() >= rules.reclaimCost()) {
            Anchor ruin = nearestRuin(level, faction, standing.anchors(), rules);
            if (ruin != null) {
                try {
                    Conflicts.reclaim(level, ruin, faction, CAUSE);
                    pay(data, standing.anchors(), rules.reclaimCost(), rules.keepStrength());
                    // A ruin needs rebuilding: its core is put right when its chunk loads, or the whole place is built
                    // there if it has no core left.
                    data.setPaper(ruin, true);
                    if (ruin.hasCore() && ruin.builtTier() == null) AnchorCores.buildCore(level, ruin);
                    return new Outcome(faction, Kind.RECLAIM, ruin, rules.reclaimCost(), "reclaimed " + ruin.name());
                } catch (Conflicts.ConflictException e) {
                    // Not a ruin after all; go on.
                }
            }
        }

        // 2. Upgrade a strong anchor, or save up for it.
        Anchor upgrade = standing.upgrade();
        if (upgrade != null) {
            AnchorTier next = AnchorTier.values()[upgrade.tier().ordinal() + 1];
            float cost = rules.upgradeCost(next);
            if (standing.spare() < cost) {
                return Outcome.nothing(faction, "is saving up to make " + upgrade.name() + " a " + next.id() + " ("
                        + Math.round(standing.spare()) + " of " + Math.round(cost) + " power)");
            }
            try {
                Conflicts.upgrade(level, upgrade, CAUSE);
                pay(data, standing.anchors(), cost, rules.keepStrength());
                return new Outcome(faction, Kind.UPGRADE, upgrade, cost, "made " + upgrade.name() + " a " + next.id());
            } catch (Conflicts.ConflictException e) {
                return Outcome.nothing(faction, e.getMessage());
            }
        }

        // 3. Found a new camp.
        if (!standing.room()) {
            return Outcome.nothing(faction, "has as many anchors as its power allows (" + standing.anchors().size() + ")");
        }
        if (standing.spare() < rules.foundCost()) {
            return Outcome.nothing(faction, "has too little power to spare (" + Math.round(standing.spare()) + " of "
                    + Math.round(rules.foundCost()) + ")");
        }
        Sites.Site site = Sites.best(level, faction, land);
        if (site == null) return Outcome.nothing(faction, "has nowhere to found a camp");
        try {
            Anchor camp = Conflicts.found(level, site.pos(), campName(site.biome()), faction, AnchorTier.CAMP, false, CAUSE);
            data.setPaper(camp, true);
            pay(data, standing.anchors(), rules.foundCost(), rules.keepStrength());
            BlockPos pos = camp.pos();
            return new Outcome(faction, Kind.FOUND, camp, rules.foundCost(),
                    "founded " + camp.name() + " at " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
        } catch (Conflicts.ConflictException e) {
            return Outcome.nothing(faction, "couldn't found a camp: " + e.getMessage());
        }
    }

    /** Where the faction stands now, in this dimension. */
    public static Standing standing(ServerLevel level, Faction faction) {
        ExpansionRules rules = ExpansionRules.current();
        TerritoryData data = TerritoryData.get(level);
        long now = level.getGameTime();
        List<Anchor> anchors = new ArrayList<>();
        float spare = 0;
        boolean losing = false, hasCapital = false;
        for (Anchor anchor : data.anchors()) {
            if (!faction.id().equals(anchor.owner()) || anchor.state() == AnchorState.RUINED) continue;
            anchors.add(anchor);
            spare += Math.max(0, anchor.strength() - rules.keepStrength());
            if (anchor.state() == AnchorState.RAIDED) losing = true;
            if (anchor.tier() == AnchorTier.CAPITAL) hasCapital = true;
        }
        long lost = ExpansionData.get(level).lastLoss(faction.id());
        if (lost != ExpansionData.NONE && now - lost < rules.warTicks()) losing = true;
        float power = Director.power(data, faction.id());
        int maxAnchors = 1 + (int) Math.floor(power / rules.powerPerAnchor());

        // The anchor full the longest goes up first. Only the seat becomes a capital, and only one.
        Anchor seat = Director.seat(data, faction.id());
        Anchor upgrade = null;
        for (Anchor anchor : anchors) {
            if (anchor.fullSince() == Anchor.NONE || now - anchor.fullSince() < rules.upgradeFullTicks()) continue;
            if (anchor.tier() == AnchorTier.CAPITAL) continue;
            if (anchor.tier() == AnchorTier.FORTRESS && (hasCapital || anchor != seat)) continue;
            if (upgrade == null || anchor.fullSince() < upgrade.fullSince()) upgrade = anchor;
        }
        return new Standing(anchors, power, spare, maxAnchors, losing, upgrade);
    }

    /**
     * The nearest ruin within reach of the faction's anchors, away from players' homes, not in another faction's land
     * and not right next to a standing anchor (it would add no land). Null if there is none.
     */
    @Nullable
    static Anchor nearestRuin(ServerLevel level, Faction faction, List<Anchor> own, ExpansionRules rules) {
        TerritoryData data = TerritoryData.get(level);
        List<BlockPos> homes = Homes.get(level.getServer()).in(level.dimension());
        Anchor best = null;
        double bestDistance = Double.MAX_VALUE;
        List<BlockPos> standing = data.anchors().stream().filter(anchor -> anchor.state() != AnchorState.RUINED)
                .map(Anchor::pos).toList();
        for (Anchor ruin : data.anchors()) {
            if (ruin.state() != AnchorState.RUINED) continue;
            if (standing.stream().anyMatch(pos -> Sites.horizontal(pos, ruin.pos()) < rules.anchorMinDistance())) continue;
            Cell cell = data.cellAt(ruin.pos());
            if (cell != null && cell.controller() != Cell.NOBODY && cell.controller() != faction.index()) continue;
            if (homes.stream().anyMatch(home -> Sites.horizontal(home, ruin.pos()) < rules.homeDistance())) continue;
            double distance = own.stream().mapToDouble(anchor -> Sites.horizontal(anchor.pos(), ruin.pos())).min().orElse(Double.MAX_VALUE);
            if (distance <= rules.reclaimDistance() && distance < bestDistance) {
                best = ruin;
                bestDistance = distance;
            }
        }
        return best;
    }

    /** Takes {@code cost} strength from the anchors, from each in proportion to what it has above {@code keep}. */
    public static void pay(TerritoryData data, List<Anchor> anchors, float cost, float keep) {
        float spare = 0;
        for (Anchor anchor : anchors) spare += Math.max(0, anchor.strength() - keep);
        if (spare <= 0 || cost <= 0) return;
        float share = Math.min(1, cost / spare);
        for (Anchor anchor : anchors.stream().sorted(Comparator.comparing(Anchor::id)).toList()) {
            float above = Math.max(0, anchor.strength() - keep);
            if (above > 0) data.setStrength(anchor, anchor.strength() - above * share);
        }
    }

    /** "Camp in the Cherry Grove", from "minecraft:cherry_grove". */
    public static String campName(String biome) {
        ResourceLocation id = ResourceLocation.tryParse(biome);
        String path = id == null ? "wilds" : id.getPath();
        return AnchorTier.CAMP.displayName() + " in the " + AnchorNames.titleCase(path.toLowerCase(Locale.ROOT));
    }
}
