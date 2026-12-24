package com.example.worldwright.march;

import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.director.Director;
import com.example.worldwright.director.DirectorRules;
import com.example.worldwright.director.Job;
import com.example.worldwright.director.Ranks;
import com.example.worldwright.director.Roster;
import com.example.worldwright.director.Rosters;
import com.example.worldwright.expansion.FactionSettings;
import com.example.worldwright.expansion.FactionSettingsFiles;
import com.example.worldwright.expansion.Temper;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * How a faction decides what group to send, from which anchor, where, and who is in it. It looks at everything it could
 * do now, scores each, and does the best:
 * <ul>
 *     <li><b>help</b> for an own anchor that was raided;</li>
 *     <li><b>raid</b> on an enemy anchor in reach that it has a fair chance against: rather near, weak ones, and more
 *     readily with an aggressive temper;</li>
 *     <li><b>supplies</b> from a strong anchor to a weak one;</li>
 *     <li><b>patrol</b> between two of its anchors, when nothing matters more.</li>
 * </ul>
 * Members are bought by rank with points ({@link Ranks}) and picked from the faction's roster, so the group is made up
 * for its errand: enough to beat the guards for a raid, a small escort for supplies.
 */
public final class Orders {
    /** No anchor gives so much that it has less strength than this left. */
    static final float KEEP = Ranks.KEEP_STRENGTH;
    /** A raid is sent with this much more than the target's guards, if the faction can. */
    static final double MARGIN = 1.25;
    /** Below this part of the target's guards, a raid isn't worth trying. */
    static final double HOPELESS = 0.6;
    /** The most strength one group of supplies carries. */
    static final float MOST_CARGO = 20;
    /** An anchor with less than this part of its most strength wants supplies, and one with more than the other can send some. */
    static final float POOR = 0.4f, RICH = 0.7f;
    /** The score is moved by up to this much by chance, so factions aren't clockwork. */
    static final double WHIM = 15;

    /**
     * One thing a faction could do.
     *
     * @param members who goes
     * @param cost    the strength it takes from {@code from}, {@code cargo} included
     */
    public record Order(March.Kind kind, Anchor from, Anchor to, List<March.Member> members, float cargo, float cost, double score) {}

    private Orders() {}

    /**
     * The faction decides, and sends the group it chose.
     *
     * @param only just this kind, or null for any
     * @return the group, or null if there was nothing to do
     */
    @Nullable
    public static March give(ServerLevel level, Faction faction, MarchRules rules, @Nullable March.Kind only) {
        for (Order order : options(level, faction, rules))
            if (only == null || order.kind() == only) return Marches.send(level, faction, order);
        return null;
    }

    /** Everything the faction could send now, best first. Empty if it sends no groups, or has as many out as it may. */
    public static List<Order> options(ServerLevel level, Faction faction, MarchRules rules) {
        FactionSettings settings = FactionSettingsFiles.of(faction.id());
        List<March> out = MarchData.get(level).of(faction.id());
        if (!settings.marches() || faction.isFallen() || out.size() >= rules.maxPerFaction()) return List.of();
        TerritoryData data = TerritoryData.get(level);
        List<Anchor> own = new ArrayList<>(), others = new ArrayList<>();
        for (Anchor anchor : data.anchors()) {
            if (anchor.owner() == null || anchor.state() == AnchorState.RUINED) continue;
            (faction.id().equals(anchor.owner()) ? own : others).add(anchor);
        }
        List<Order> orders = new ArrayList<>();
        for (Anchor to : own) {
            // One group for one errand: not a second to the same place while the first is under way.
            if (underWay(out, to)) continue;
            add(orders, help(level, own, to, rules));
            add(orders, supply(level, own, to, rules));
            // One patrol at a time, so there are groups left for what matters more.
            if (out.stream().noneMatch(march -> march.kind() == March.Kind.PATROL)) add(orders, patrol(level, own, to, rules));
        }
        FactionRegistry registry = FactionRegistry.get(level.getServer());
        for (Anchor to : others) {
            Faction owner = registry.get(to.owner());
            if (owner == null || !faction.isEnemyOf(owner) || underWay(out, to)) continue;
            add(orders, raid(level, faction, settings, own, to, out, rules));
        }
        orders.sort(Comparator.comparingDouble(Order::score).reversed());
        return orders;
    }

    private static void add(List<Order> orders, @Nullable Order order) {
        if (order != null) orders.add(order);
    }

    private static boolean underWay(List<March> out, Anchor to) {
        return out.stream().anyMatch(march -> !march.returning() && march.target().equals(to.id()));
    }

    // ------------------------------------------------------------------ the errands

    @Nullable
    private static Order help(ServerLevel level, List<Anchor> own, Anchor to, MarchRules rules) {
        if (to.state() != AnchorState.RAIDED) return null;
        Anchor from = nearest(own, to, rules, KEEP + 2 * Marches.STRENGTH_PER_POINT);
        if (from == null) return null;
        List<March.Member> members = pick(level, March.Kind.HELP, from, afford(from, 2 * Ranks.level(to.tier())), Ranks.maxRank(to.tier()));
        boolean seat = Director.seat(TerritoryData.get(level), to.owner()) == to;
        return order(March.Kind.HELP, from, to, members, 0, 100 + (seat ? 20 : 0), level.random);
    }

    @Nullable
    private static Order supply(ServerLevel level, List<Anchor> own, Anchor to, MarchRules rules) {
        if (to.strength() >= to.tier().maxStrength * POOR) return null;
        Anchor from = own.stream().filter(anchor -> anchor != to && anchor.state() == AnchorState.ACTIVE
                        && anchor.strength() >= anchor.tier().maxStrength * RICH && distance(anchor, to) <= rules.range())
                .min(Comparator.comparingDouble(anchor -> distance(anchor, to))).orElse(null);
        if (from == null) return null;
        List<March.Member> members = pick(level, March.Kind.SUPPLY, from, afford(from, 2), Ranks.maxRank(from.tier()));
        float cargo = Math.min(MOST_CARGO, (from.strength() - KEEP) / 2);
        return order(March.Kind.SUPPLY, from, to, members, cargo, 45, level.random);
    }

    @Nullable
    private static Order patrol(ServerLevel level, List<Anchor> own, Anchor to, MarchRules rules) {
        Anchor from = nearest(own, to, rules, KEEP + 2 * Marches.STRENGTH_PER_POINT);
        if (from == null) return null;
        List<March.Member> members = pick(level, March.Kind.PATROL, from, afford(from, 1 + Ranks.level(from.tier())), Ranks.maxRank(from.tier()));
        return order(March.Kind.PATROL, from, to, members, 0, 25, level.random);
    }

    @Nullable
    private static Order raid(ServerLevel level, Faction faction, FactionSettings settings, List<Anchor> own, Anchor to,
                              List<March> out, MarchRules rules) {
        DirectorRules director = DirectorRules.current();
        if (!director.raids()) return null;
        // Safe for a while after it changed hands.
        if (to.cooldownUntil() != Anchor.NONE && level.getGameTime() < to.cooldownUntil()) return null;
        Anchor from = own.stream().filter(anchor -> anchor.state() == AnchorState.ACTIVE && anchor.strength() >= director.raidMinStrength()
                        && Director.raidWait(level, anchor) == 0 && distance(anchor, to) <= rules.range())
                .min(Comparator.comparingDouble(anchor -> distance(anchor, to))).orElse(null);
        if (from == null) return null;
        // The faction's power pays for every raid it has out, this one too.
        TerritoryData data = TerritoryData.get(level);
        int fighting = out.stream().filter(march -> march.kind() == March.Kind.RAID).mapToInt(March::points).sum();
        int may = (int) (Director.power(data, faction.id()) / Ranks.POWER_PER_POINT) - fighting;
        double defence = Marches.defence(level, to);
        int wanted = Math.max(Ranks.raidPoints(to.tier()), (int) Math.ceil(defence * MARGIN));
        List<March.Member> members = pick(level, March.Kind.RAID, from, afford(from, Math.min(wanted, may)), Ranks.maxRank(to.tier()));
        if (members.isEmpty()) return null;
        // The leader comes along against an enemy's own seat.
        Anchor seat = Director.seat(data, faction.id());
        if (seat != null && Director.seat(data, to.owner()) == to && Director.leaderAtHome(level, faction.id())) {
            Roster.Entry leader = Rosters.of(faction.id()).pick(Job.GARRISON, seat.tier(), entry -> entry.rank() == Ranks.LEADER, level.random);
            if (leader != null) members.addFirst(new March.Member(leader.id(), leader.rank()));
        }
        double force = members.stream().mapToInt(member -> Ranks.cost(member.rank)).sum();
        if (force < defence * HOPELESS) return null;
        double score = 40 + 30 * (1 - distance(from, to) / rules.range()) + 30 * (1 - to.strength() / to.tier().maxStrength)
                + (to.state() == AnchorState.RAIDED ? 10 : 0)
                + (settings.temper() == Temper.AGGRESSIVE ? 20 : settings.temper() == Temper.CAUTIOUS ? -20 : 0);
        return order(March.Kind.RAID, from, to, members, 0, score, level.random);
    }

    @Nullable
    private static Order order(March.Kind kind, Anchor from, Anchor to, List<March.Member> members, float cargo, double score, RandomSource random) {
        if (members.isEmpty()) return null;
        int points = members.stream().filter(member -> member.rank < Ranks.LEADER).mapToInt(member -> Ranks.cost(member.rank)).sum();
        float cost = points * Marches.STRENGTH_PER_POINT + cargo;
        return new Order(kind, from, to, members, cargo, Math.min(cost, from.strength()), score + random.nextDouble() * WHIM);
    }

    // ------------------------------------------------------------------ who

    /** Up to {@code wanted} points, as far as the anchor's strength allows. */
    private static int afford(Anchor from, int wanted) {
        return Math.max(0, Math.min(wanted, (int) Math.floor((from.strength() - KEEP) / Marches.STRENGTH_PER_POINT)));
    }

    /** The members {@code points} buy for this errand, highest rank first, picked from the roster of the anchor's faction. */
    private static List<March.Member> pick(ServerLevel level, March.Kind kind, Anchor from, int points, int maxRank) {
        Roster roster = Rosters.of(from.owner());
        AnchorTier tier = from.tier();
        List<March.Member> members = new ArrayList<>();
        for (int rank : Ranks.buy(points, maxRank, DirectorRules.current().raidPartyMax(), roster.ranks(kind.roster, tier))) {
            Roster.Entry entry = roster.pick(kind.roster, tier, candidate -> candidate.rank() == rank, level.random);
            if (entry != null) members.add(new March.Member(entry.id(), entry.rank()));
        }
        return members;
    }

    /** The nearest other own anchor in range that is doing well and has at least this much strength. */
    @Nullable
    private static Anchor nearest(List<Anchor> own, Anchor to, MarchRules rules, float strength) {
        return own.stream().filter(anchor -> anchor != to && anchor.state() == AnchorState.ACTIVE && anchor.strength() >= strength
                        && distance(anchor, to) <= rules.range())
                .min(Comparator.comparingDouble(anchor -> distance(anchor, to))).orElse(null);
    }

    private static double distance(Anchor a, Anchor b) {
        BlockPos from = a.pos(), to = b.pos();
        return Director.horizontal(from, to);
    }
}
