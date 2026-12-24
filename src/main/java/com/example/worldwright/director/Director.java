package com.example.worldwright.director;

import com.example.worldwright.ModAttachments;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.Sieges;
import com.example.worldwright.expansion.DragonWait;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.link.MobwrightLink;
import com.example.worldwright.march.MarchData;
import com.example.worldwright.march.MarchRules;
import com.example.worldwright.structure.Floors;
import com.example.worldwright.territory.Cell;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/**
 * The faction director (M2 design doc, "the faction director"): brings each faction's own mobs and NPCs onto its land.
 * Every pass, around each player:
 * <ul>
 *     <li>anchors with a core keep their guards, bought with points ({@link Ranks}), and outposts and bigger their
 *     residents by day. The faction's leader (rank 5) lives at its seat;</li>
 *     <li>the faction that owns the player's cell sends patrols;</li>
 *     <li>with marches off, anchors near an enemy core send a raiding party sized for it, now and then, as far as the
 *     faction's power allows. With them on, raids walk in as marches
 *     ({@link com.example.worldwright.march.Marches}) and the director leaves them to it;</li>
 *     <li>a fortress or capital under siege calls in reinforcements once, paid by the faction's other anchors;</li>
 *     <li>ruined anchors gather ruin mobs, at night or when a player comes close.</li>
 * </ul>
 * Everything it brings in is tagged ({@link Directed}), so it can count what is out and clean up what no longer
 * belongs anywhere. It spawns through Mobwright, so without Mobwright it does nothing.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class Director {
    /** Raiders are sent on toward their core this often. */
    static final int STEER_TICKS = 40;
    /** Ruin mobs gather by day too when a player is this close. */
    static final double RUIN_WAKE_DISTANCE = 32;

    public interface Spawner {
        @Nullable
        Entity spawn(ServerLevel level, String id, Vec3 position, float yaw);
    }

    /** For tests, which have no Mobwright: spawns in its place when set. */
    @Nullable
    static Spawner spawner;

    /** When each anchor may next send raiders, by dimension and anchor id. Not saved: a restart lets them raid again. */
    private static final Map<String, Long> NEXT_RAID = new HashMap<>();
    /** When a killed leader may be back, by dimension and faction id. Not saved either. */
    private static final Map<String, Long> LEADER_BACK = new HashMap<>();
    /** Anchors that called in reinforcements during the siege they're under now, by dimension and anchor id. */
    private static final Set<String> REINFORCED = new HashSet<>();

    private Director() {}

    public static boolean canSpawn() {
        return spawner != null || MobwrightLink.isAvailable();
    }

    /** Whether the director can bring in this mob or NPC: Mobwright knows it (or a test stands in for Mobwright). */
    public static boolean canSpawn(String id) {
        return spawner != null || MobwrightLink.knows(id);
    }

    /** Brings in a Mobwright mob or NPC, untagged. Null if it can't. */
    @Nullable
    public static Entity spawnUntagged(ServerLevel level, String id, Vec3 position, float yaw) {
        return spawner != null ? spawner.spawn(level, id, position, yaw) : MobwrightLink.spawn(level, id, position, yaw);
    }

    // ------------------------------------------------------------------ ticking

    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.overworld() == null || !canSpawn()) return;
        DirectorRules rules = DirectorRules.current();
        if (!rules.enabled()) return;
        int now = server.getTickCount();
        boolean pass = now % rules.interval() == 0;
        if (now % STEER_TICKS != 0 && !pass) return;
        int left = rules.maxSpawnsPerPass();
        if (MarchRules.current().enabled()) rules = rules.withoutRaids();
        for (ServerLevel level : server.getAllLevels()) {
            if (!Simulation.enabledIn(level) || level.players().isEmpty()) continue;
            if (now % STEER_TICKS == 0) steer(level);
            // Nobody comes to the End before its dragon is killed.
            if (pass && level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING) && !DragonWait.waits(level))
                left -= pass(level, level.players(), rules, left);
        }
    }

    @SubscribeEvent
    static void stopped(ServerStoppedEvent event) {
        NEXT_RAID.clear();
        LEADER_BACK.clear();
        REINFORCED.clear();
    }

    /** A killed leader is back at the seat only after a while. */
    @SubscribeEvent
    static void died(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level) || !event.getEntity().hasData(ModAttachments.DIRECTED)) return;
        Directed directed = event.getEntity().getData(ModAttachments.DIRECTED);
        if (directed.rank() == Ranks.LEADER && (directed.job() == Job.GARRISON || directed.job() == Job.RAID))
            LEADER_BACK.put(level.dimension().location() + "/" + directed.faction(), level.getGameTime() + DirectorRules.current().leaderReturnTicks());
    }

    /** A leader that died on a march nobody saw. */
    public static void leaderDied(ServerLevel level, String faction) {
        LEADER_BACK.put(level.dimension().location() + "/" + faction, level.getGameTime() + DirectorRules.current().leaderReturnTicks());
    }

    /** The anchor sent raiders: it waits before the next. */
    public static void raidSent(ServerLevel level, Anchor anchor) {
        NEXT_RAID.put(key(level, anchor), level.getGameTime() + DirectorRules.current().raidIntervalTicks());
    }

    /** Whether the faction has a leader at home who could go along on a march. */
    public static boolean leaderAtHome(ServerLevel level, String faction) {
        Pass pass = new Pass(level, List.of(), DirectorRules.current(), 0);
        pass.survey(false);
        Anchor seat = seat(pass.data, faction);
        return seat != null && !pass.raidingLeaders.contains(faction) && pass.leaderMayReturn(faction)
                && Rosters.of(faction).ranks(Job.GARRISON, seat.tier()).contains(Ranks.LEADER);
    }

    /** The leader leaves the seat for a march. */
    public static void leaderLeaves(ServerLevel level, String faction) {
        for (Entity entity : level.getAllEntities()) {
            if (!entity.hasData(ModAttachments.DIRECTED)) continue;
            Directed directed = entity.getData(ModAttachments.DIRECTED);
            if (directed.rank() == Ranks.LEADER && directed.job() == Job.GARRISON && faction.equals(directed.faction())) entity.discard();
        }
    }

    /**
     * One pass in one dimension, around these players.
     *
     * @return how many mobs and NPCs came, at most {@code maxSpawns}
     */
    public static int pass(ServerLevel level, List<? extends ServerPlayer> players, DirectorRules rules, int maxSpawns) {
        if (maxSpawns <= 0) return 0;
        Pass pass = new Pass(level, players, rules, maxSpawns);
        pass.survey(true);
        for (ServerPlayer player : players) {
            if (player.isSpectator() || !player.isAlive()) continue;
            List<Anchor> near = new ArrayList<>();
            for (Anchor anchor : pass.data.anchors())
                if (horizontal(anchor.pos(), player.blockPosition()) <= rules.range()) near.add(anchor);
            near.sort(Comparator.comparingDouble(anchor -> horizontal(anchor.pos(), player.blockPosition())));
            for (Anchor anchor : near) {
                if (pass.left <= 0) return pass.spawned;
                if (pass.done.add(anchor.id())) pass.atCore(anchor);
            }
            if (pass.left > 0) pass.patrol(player);
            for (Anchor target : near) {
                if (pass.left <= 0) return pass.spawned;
                pass.raid(target);
            }
        }
        return pass.spawned;
    }

    /** What is out now, by anchor id and job, without removing anything. For /ww director status. */
    public static Map<String, Map<Job, Integer>> counts(ServerLevel level) {
        Pass pass = new Pass(level, level.players(), DirectorRules.current(), 0);
        pass.survey(false);
        return pass.counts;
    }

    /** The most of each job an anchor keeps out, in heads. Raids count parties. */
    public static Map<Job, Integer> budgets(ServerLevel level, Anchor anchor, DirectorRules rules) {
        Map<Job, Integer> budgets = new EnumMap<>(Job.class);
        if (anchor.state() == AnchorState.RUINED) {
            budgets.put(Job.RUIN, anchor.hasCore() ? rules.ruinCount() : 0);
            return budgets;
        }
        float strength = effectiveStrength(anchor);
        int guards = 0;
        if (anchor.hasCore() && anchor.owner() != null) {
            Roster roster = Rosters.of(anchor.owner());
            guards = guardPlan(anchor, roster, rules).size();
            if (anchor == seat(TerritoryData.get(level), anchor.owner()) && roster.ranks(Job.GARRISON, anchor.tier()).contains(Ranks.LEADER)) guards++;
        }
        budgets.put(Job.GARRISON, guards);
        budgets.put(Job.RESIDENT, anchor.hasCore() ? residentBudget(anchor) : 0);
        budgets.put(Job.PATROL, rules.patrolBudget(strength));
        return budgets;
    }

    /** Ticks until an anchor may send raiders again. 0 if it may now. */
    public static long raidWait(ServerLevel level, Anchor anchor) {
        Long next = NEXT_RAID.get(key(level, anchor));
        return next == null ? 0 : Math.max(0, next - level.getGameTime());
    }

    /** The ranks of the guards an anchor keeps, highest first, leaving out the leader. */
    public static List<Integer> guardPlan(Anchor anchor, Roster roster, DirectorRules rules) {
        Set<Integer> ranks = new HashSet<>(roster.ranks(Job.GARRISON, anchor.tier()));
        ranks.remove(Ranks.LEADER);
        return Ranks.buy(rules.guardPoints(effectiveStrength(anchor), anchor.tier()), Ranks.maxRank(anchor.tier()),
                rules.maxGarrison(), ranks);
    }

    /**
     * A faction's seat, where its leader lives: its capital, or else its biggest anchor, the strongest of those on a tie.
     * Only standing anchors with a core count. Null if it has none.
     */
    @Nullable
    public static Anchor seat(TerritoryData data, String faction) {
        Anchor seat = null;
        for (Anchor anchor : data.anchors()) {
            if (!faction.equals(anchor.owner()) || anchor.state() == AnchorState.RUINED || !anchor.hasCore()) continue;
            if (seat == null || anchor.tier().ordinal() > seat.tier().ordinal()
                    || anchor.tier() == seat.tier() && anchor.strength() > seat.strength()) seat = anchor;
        }
        return seat;
    }

    /** A faction's power: the strength of all its standing anchors in this dimension. */
    public static float power(TerritoryData data, String faction) {
        float power = 0;
        for (Anchor anchor : data.anchors())
            if (faction.equals(anchor.owner()) && anchor.state() != AnchorState.RUINED) power += anchor.strength();
        return power;
    }

    static float effectiveStrength(Anchor anchor) {
        return anchor.strength() * anchor.state().factor;
    }

    /** Outposts keep one resident, villages two, and so on. Only while the anchor is doing well. */
    static int residentBudget(Anchor anchor) {
        return anchor.state() == AnchorState.ACTIVE ? anchor.tier().ordinal() : 0;
    }

    // ------------------------------------------------------------------ by hand

    /**
     * Brings in one mob or NPC for a job next to {@code where}, for {@code anchor}, the way a pass would, but without
     * budgets or distance to players. For raids, a whole party going for the nearest enemy core in range.
     *
     * @return what came, or a reason in words why nothing did
     */
    public static Object spawnByHand(ServerLevel level, Anchor anchor, Job job, BlockPos where) {
        if (!canSpawn()) return "Mobwright isn't installed";
        DirectorRules rules = DirectorRules.current();
        Pass pass = new Pass(level, List.of(), rules, job == Job.RAID || job == Job.REINFORCEMENT ? Math.max(rules.raidPartyMax() + 1, rules.maxGarrison()) : 1);
        pass.survey(false);
        if (job == Job.RUIN) {
            if (anchor.state() != AnchorState.RUINED) return anchor.name() + " isn't a ruin";
        } else if (anchor.owner() == null || anchor.state() == AnchorState.RUINED) {
            return anchor.name() + " has no owner";
        }
        if (job == Job.RAID) {
            Anchor target = pass.raidTarget(anchor);
            if (target == null) return "No enemy core within " + (int) rules.raidRange() + " blocks of " + anchor.name();
            List<Entity> party = pass.sendParty(anchor, target, where, 0);
            if (party.isEmpty() && pass.noRoom) return "No room for a raid party to stand within 5 blocks of you";
            return party.isEmpty() ? nothingFits(anchor, job) : party;
        }
        if (job == Job.REINFORCEMENT) {
            // By hand, whether or not it already called them in this siege.
            REINFORCED.remove(key(level, anchor));
            List<Entity> came = pass.reinforce(anchor, where);
            return came.isEmpty() ? anchor.name() + " can't call in reinforcements (a fortress or capital, with other anchors to pay)" : came;
        }
        Roster roster = job == Job.RUIN ? Rosters.ruins() : Rosters.of(anchor.owner());
        BlockPos spot = findSpot(level, where, 1, 5, List.of(), 0, pos -> true, level.random);
        if (spot == null) return "No room to stand near you";
        Entity entity = pass.spawnOne(roster, job, rank -> rank < Ranks.LEADER, anchor, job == Job.RUIN ? "" : anchor.owner(), Optional.empty(), spot);
        return entity == null ? nothingFits(anchor, job) : List.of(entity);
    }

    private static String nothingFits(Anchor anchor, Job job) {
        String whose = job == Job.RUIN ? "the ruin roster" : anchor.owner() + "'s roster";
        String tier = anchor.tier().id();
        return "Nothing in " + whose + " does the job " + job.id() + " at " + ("aeiou".indexOf(tier.charAt(0)) >= 0 ? "an " : "a ") + tier;
    }

    // ------------------------------------------------------------------ one pass

    private static final class Pass {
        final ServerLevel level;
        final List<? extends ServerPlayer> players;
        final DirectorRules rules;
        final TerritoryData data;
        final FactionRegistry registry;
        final RandomSource random;
        final Map<String, Map<Job, Integer>> counts = new HashMap<>();
        /** Guards out by anchor id, counted by rank (index 1 to 5). */
        final Map<String, int[]> guardRanks = new HashMap<>();
        /** What each faction's raiding parties out now are worth, in points. */
        final Map<String, Integer> raidPoints = new HashMap<>();
        /** Factions whose leader is out, at home or on a raid. */
        final Set<String> leaders = new HashSet<>();
        /** Factions whose leader is out on a raid; the seat is without them until they're gone. */
        final Set<String> raidingLeaders = new HashSet<>();
        /** Anchors that had their turn at their core this pass, and "patrol:"/"raid:" turns. */
        final Set<String> done = new HashSet<>();
        int left;
        int spawned;
        /** Set when the last party found nowhere to start. */
        boolean noRoom;

        Pass(ServerLevel level, List<? extends ServerPlayer> players, DirectorRules rules, int left) {
            this.level = level;
            this.players = players;
            this.rules = rules;
            this.data = TerritoryData.get(level);
            this.registry = FactionRegistry.get(level.getServer());
            this.random = level.random;
            this.left = left;
        }

        int count(Anchor anchor, Job job) {
            Map<Job, Integer> jobs = counts.get(anchor.id());
            return jobs == null ? 0 : jobs.getOrDefault(job, 0);
        }

        void add(String anchor, Directed directed) {
            counts.computeIfAbsent(anchor, id -> new EnumMap<>(Job.class)).merge(directed.job(), 1, Integer::sum);
            if (directed.job() == Job.GARRISON) {
                guardRanks.computeIfAbsent(anchor, id -> new int[Ranks.LEADER + 1])[directed.rank()]++;
                if (directed.rank() == Ranks.LEADER) leaders.add(directed.faction());
            }
            if (directed.job() == Job.RAID && directed.rank() == Ranks.LEADER) {
                // The leader goes along for free, as at home.
                leaders.add(directed.faction());
                raidingLeaders.add(directed.faction());
            } else if (directed.job() == Job.RAID) {
                raidPoints.merge(directed.faction(), Ranks.cost(directed.rank()), Integer::sum);
            }
        }

        /** Counts what is out. With {@code clean}, also removes what no longer belongs anywhere. */
        void survey(boolean clean) {
            // Leaders on a march, whether or not anyone sees it, aren't at home.
            for (String faction : MarchData.get(level).leadersAway()) {
                leaders.add(faction);
                raidingLeaders.add(faction);
            }
            List<Entity> tagged = new ArrayList<>();
            // The dying still show for a moment; they don't count.
            for (Entity entity : level.getAllEntities()) if (entity.isAlive() && entity.hasData(ModAttachments.DIRECTED)) tagged.add(entity);
            // Which leaders are out raiding first, so one left at home in the meantime doesn't count.
            for (Entity entity : tagged) {
                Directed directed = entity.getData(ModAttachments.DIRECTED);
                if (directed.job() == Job.RAID && directed.rank() == Ranks.LEADER && belongs(directed)) raidingLeaders.add(directed.faction());
            }
            for (Entity entity : tagged) {
                Directed directed = entity.getData(ModAttachments.DIRECTED);
                if (!belongs(directed)) {
                    if (clean && (directed.job() == Job.RESIDENT || !playerNear(players, entity.position(), DirectorRules.UNSEEN_DISTANCE)))
                        entity.discard();
                    continue;
                }
                boolean roams = directed.job() == Job.PATROL || directed.job() == Job.RAID || directed.job() == Job.REINFORCEMENT;
                if (clean && roams && !directed.marching() && !playerNear(players, entity.position(), DirectorRules.FORGET_DISTANCE)) {
                    entity.discard();
                    continue;
                }
                add(directed.anchor(), directed);
            }
        }

        /** Whether a tagged mob still has a place: its anchor stands, is still its faction's, and a raid's target is still an enemy's. */
        boolean belongs(Directed directed) {
            if (directed.marching()) return MarchData.get(level).byTag(directed.march()) != null;
            Anchor anchor = data.anchor(directed.anchor());
            if (anchor == null) return false;
            if (directed.job() == Job.RUIN) return anchor.state() == AnchorState.RUINED;
            if (anchor.state() == AnchorState.RUINED || !directed.faction().equals(anchor.owner())) return false;
            // The leader belongs at the seat. If another anchor became the seat, they move there.
            if (directed.rank() == Ranks.LEADER && directed.job() == Job.GARRISON)
                return seat(data, directed.faction()) == anchor && !raidingLeaders.contains(directed.faction());
            if (directed.job() != Job.RAID) return true;
            Anchor target = directed.target().map(data::anchorAt).orElse(null);
            return target != null && target.owner() != null && target.state() != AnchorState.RUINED
                    && !target.owner().equals(directed.faction());
        }

        /** Guards, residents or ruin mobs at an anchor's core. */
        void atCore(Anchor anchor) {
            if (!anchor.hasCore()) return;
            if (anchor.state() == AnchorState.RUINED) {
                boolean awake = level.isNight() || playerNear(players, Vec3.atCenterOf(anchor.pos()), RUIN_WAKE_DISTANCE);
                if (awake && count(anchor, Job.RUIN) < rules.ruinCount()) nearCore(Rosters.ruins(), Job.RUIN, rank -> true, anchor, "");
                return;
            }
            Faction owner = anchor.owner() == null ? null : registry.get(anchor.owner());
            if (owner == null) return;
            if (Sieges.underSiege(level, anchor)) {
                reinforce(anchor, null);
                return;
            }
            REINFORCED.remove(key(level, anchor));
            Roster roster = Rosters.of(owner.id());
            // The leader, at the seat, whatever its level and not paid from guard points.
            if (!leaders.contains(owner.id()) && seat(data, owner.id()) == anchor && leaderMayReturn(owner.id())
                    && roster.ranks(Job.GARRISON, anchor.tier()).contains(Ranks.LEADER)
                    && nearCore(roster, Job.GARRISON, rank -> rank == Ranks.LEADER, anchor, owner.id()) != null) return;
            int missing = firstMissing(guardPlan(anchor, roster, rules), guardRanks.get(anchor.id()));
            if (missing > 0 && nearCore(roster, Job.GARRISON, rank -> rank == missing, anchor, owner.id()) != null) return;
            if (level.isDay() && count(anchor, Job.RESIDENT) < residentBudget(anchor))
                nearCore(roster, Job.RESIDENT, rank -> rank < Ranks.LEADER, anchor, owner.id());
        }

        boolean leaderMayReturn(String faction) {
            Long back = LEADER_BACK.get(level.dimension().location() + "/" + faction);
            return back == null || back <= level.getGameTime();
        }

        @Nullable
        Entity nearCore(Roster roster, Job job, IntPredicate ranks, Anchor anchor, String faction) {
            if (!roster.has(job)) return null;
            BlockPos spot = findSpot(level, anchor.pos(), 3, 12, players, DirectorRules.CORE_PLAYER_DISTANCE, pos -> true, random);
            return spot == null ? null : spawnOne(roster, job, ranks, anchor, faction, Optional.empty(), spot);
        }

        /**
         * Once per siege, fighters for a besieged fortress or capital, paid by the faction's other anchors. They walk in
         * from the nearest of those, or start {@code where} when it's given.
         */
        List<Entity> reinforce(Anchor anchor, @Nullable BlockPos where) {
            List<Entity> came = new ArrayList<>();
            String key = key(level, anchor);
            if (anchor.owner() == null || REINFORCED.contains(key)) return came;
            String faction = anchor.owner();
            int points = Ranks.reinforcementPoints(anchor.tier(), seat(data, faction) == anchor);
            if (points <= 0) return came;
            REINFORCED.add(key);
            List<Anchor> payers = new ArrayList<>();
            float spare = 0;
            for (Anchor other : data.anchors()) {
                if (other == anchor || !faction.equals(other.owner()) || other.state() == AnchorState.RUINED) continue;
                payers.add(other);
                spare += Math.max(0, other.strength() - Ranks.KEEP_STRENGTH);
            }
            payers.sort(Comparator.comparingDouble(other -> horizontal(other.pos(), anchor.pos())));
            int affordable = Math.min(points, (int) Math.floor(spare / Ranks.STRENGTH_PER_REINFORCEMENT));
            Roster roster = Rosters.of(faction);
            Set<Integer> ranks = new HashSet<>(roster.ranks(Job.GARRISON, anchor.tier()));
            ranks.remove(Ranks.LEADER);
            List<Integer> plan = Ranks.buy(affordable, Ranks.maxRank(anchor.tier()), Math.min(left, rules.maxGarrison()), ranks);
            if (plan.isEmpty()) return came;
            BlockPos start;
            if (where != null) {
                start = findSpot(level, where, 1, 5, List.of(), 0, pos -> true, random);
            } else {
                BlockPos toward = payers.isEmpty() ? null : payers.getFirst().pos();
                start = toward == null ? null : besideTarget(toward, anchor.pos(), 32, rules.minPlayerDistance());
                if (start == null) start = findSpot(level, anchor.pos(), 24, 40, players, rules.minPlayerDistance(), pos -> true, random);
            }
            if (start == null) return came;
            Optional<BlockPos> aim = Optional.of(anchor.pos());
            int spent = 0;
            for (int rank : plan) {
                BlockPos spot = came.isEmpty() ? start : findSpot(level, start, 0, 4, List.of(), 0, pos -> true, random);
                Entity fighter = spot == null ? null : spawnOne(roster, Job.REINFORCEMENT, r -> r == rank, anchor, faction, aim, spot);
                if (fighter == null) continue;
                came.add(fighter);
                spent += Ranks.cost(rank);
            }
            float owed = spent * Ranks.STRENGTH_PER_REINFORCEMENT;
            for (Anchor payer : payers) {
                if (owed <= 0) break;
                float take = Math.min(owed, Math.max(0, payer.strength() - Ranks.KEEP_STRENGTH));
                if (take <= 0) continue;
                data.setStrength(payer, payer.strength() - take);
                owed -= take;
            }
            return came;
        }

        /** A patrol from the faction that owns the player's cell, if it's below its budget. */
        void patrol(ServerPlayer player) {
            Cell cell = data.cellAt(player.blockPosition());
            if (cell == null || cell.contested()) return;
            Faction owner = registry.byIndex(cell.controller());
            if (owner == null) return;
            Anchor home = null;
            double best = Double.MAX_VALUE;
            for (Anchor anchor : data.anchors()) {
                if (!owner.id().equals(anchor.owner()) || anchor.state() == AnchorState.RUINED) continue;
                double distance = horizontal(anchor.pos(), player.blockPosition());
                if (distance < best) {
                    best = distance;
                    home = anchor;
                }
            }
            if (home == null || !done.add("patrol:" + home.id())) return;
            if (count(home, Job.PATROL) >= rules.patrolBudget(effectiveStrength(home))) return;
            int maxRank = Ranks.maxRank(home.tier());
            Roster roster = Rosters.of(owner.id());
            if (!roster.has(Job.PATROL)) return;
            int index = owner.index();
            BlockPos spot = findSpot(level, player.blockPosition(), rules.minPlayerDistance(), rules.minPlayerDistance() + 24,
                    players, rules.minPlayerDistance(), pos -> {
                        Cell there = data.cellAt(pos);
                        return there != null && !there.contested() && there.controller() == index;
                    }, random);
            if (spot != null) spawnOne(roster, Job.PATROL, rank -> rank <= maxRank, home, owner.id(), Optional.empty(), spot);
        }

        /** A raiding party at {@code target}, from the nearest enemy anchor that is ready to send one. */
        void raid(Anchor target) {
            if (!rules.raids() || !target.hasCore() || target.owner() == null || target.state() == AnchorState.RUINED) return;
            Faction victim = registry.get(target.owner());
            if (victim == null) return;
            Anchor from = null;
            double best = Double.MAX_VALUE;
            for (Anchor anchor : data.anchors()) {
                if (!canRaid(anchor, target, victim)) continue;
                double distance = horizontal(anchor.pos(), target.pos());
                if (distance < best) {
                    best = distance;
                    from = anchor;
                }
            }
            if (from == null || !done.add("raid:" + from.id())) return;
            if (!sendParty(from, target, null, rules.minPlayerDistance()).isEmpty())
                NEXT_RAID.put(key(level, from), level.getGameTime() + rules.raidIntervalTicks());
        }

        boolean canRaid(Anchor anchor, Anchor target, Faction victim) {
            if (anchor == target || anchor.owner() == null || anchor.state() != AnchorState.ACTIVE) return false;
            if (anchor.strength() < rules.raidMinStrength() || horizontal(anchor.pos(), target.pos()) > rules.raidRange()) return false;
            Faction attacker = registry.get(anchor.owner());
            if (attacker == null || !attacker.isEnemyOf(victim) || count(anchor, Job.RAID) > 0) return false;
            // The faction's power pays for every party it has out, this one too.
            int out = raidPoints.getOrDefault(attacker.id(), 0);
            if (out + Ranks.raidPoints(target.tier()) > power(data, attacker.id()) / Ranks.POWER_PER_POINT) return false;
            Long next = NEXT_RAID.get(key(level, anchor));
            return next == null || next <= level.getGameTime();
        }

        /** The nearest enemy core in raid range of an anchor, for raids by hand. */
        @Nullable
        Anchor raidTarget(Anchor from) {
            Faction attacker = from.owner() == null ? null : registry.get(from.owner());
            if (attacker == null) return null;
            Anchor best = null;
            for (Anchor anchor : data.anchors()) {
                if (anchor == from || !anchor.hasCore() || anchor.owner() == null || anchor.state() == AnchorState.RUINED) continue;
                Faction owner = registry.get(anchor.owner());
                if (owner == null || !attacker.isEnemyOf(owner) || horizontal(anchor.pos(), from.pos()) > rules.raidRange()) continue;
                if (best == null || horizontal(anchor.pos(), from.pos()) < horizontal(best.pos(), from.pos())) best = anchor;
            }
            return best;
        }

        /**
         * Sends a party from {@code from} at {@code target}. It starts {@code where}, or if that's null, about 40 blocks
         * from the target on the side {@code from} lies.
         */
        List<Entity> sendParty(Anchor from, Anchor target, @Nullable BlockPos where, double playerDistance) {
            List<Entity> party = new ArrayList<>();
            Roster roster = Rosters.of(from.owner());
            if (!roster.has(Job.RAID)) return party;
            Set<Integer> ranks = new HashSet<>(roster.ranks(Job.RAID, from.tier()));
            ranks.remove(Ranks.LEADER);
            List<Integer> plan = Ranks.buy(Ranks.raidPoints(target.tier()), Ranks.maxRank(target.tier()),
                    Math.min(left, rules.raidPartyMax()), ranks);
            if (plan.isEmpty()) return party;
            BlockPos start = where;
            if (start == null) {
                start = besideTarget(from.pos(), target.pos(), 40, playerDistance);
                if (start == null) start = findSpot(level, target.pos(), 32, 56, players, playerDistance, pos -> true, random);
            } else {
                start = findSpot(level, start, 1, 5, List.of(), 0, pos -> true, random);
            }
            if (start == null) {
                noRoom = true;
                return party;
            }
            Optional<BlockPos> aim = Optional.of(target.pos());
            // On an enemy's own seat, the faction's leader leads the party, leaving their seat for it.
            if (leaderJoins(from, target)) {
                Entity leader = spawnOne(roster, Job.GARRISON, Job.RAID, r -> r == Ranks.LEADER, from, from.owner(), aim, start);
                if (leader != null) {
                    party.add(leader);
                    leaveSeat(from.owner(), leader);
                }
            }
            // Highest rank first, so the party's leader comes even if the rest don't fit.
            for (int rank : plan) {
                BlockPos spot = party.isEmpty() ? start : findSpot(level, start, 0, 4, List.of(), 0, pos -> true, random);
                Entity raider = spot == null ? null : spawnOne(roster, Job.RAID, r -> r == rank, from, from.owner(), aim, spot);
                if (raider != null) party.add(raider);
            }
            return party;
        }

        /**
         * Whether the faction's leader goes with a party from {@code from} at {@code target}: only at an enemy's seat, only
         * if their own roster has a leader, and only if the leader is neither out raiding already nor waiting to come back.
         */
        boolean leaderJoins(Anchor from, Anchor target) {
            String faction = from.owner();
            if (faction == null || target.owner() == null || seat(data, target.owner()) != target) return false;
            if (raidingLeaders.contains(faction) || !leaderMayReturn(faction)) return false;
            Anchor seat = seat(data, faction);
            return seat != null && Rosters.of(faction).ranks(Job.GARRISON, seat.tier()).contains(Ranks.LEADER);
        }

        /** The leader at home goes, since there is only one. */
        void leaveSeat(String faction, Entity raider) {
            raidingLeaders.add(faction);
            for (Entity entity : level.getAllEntities()) {
                if (entity == raider || !entity.hasData(ModAttachments.DIRECTED)) continue;
                Directed directed = entity.getData(ModAttachments.DIRECTED);
                if (directed.rank() == Ranks.LEADER && directed.job() == Job.GARRISON && faction.equals(directed.faction()))
                    entity.discard();
            }
        }

        /** A spot up to {@code reach} blocks from {@code target} on the side {@code from} lies. Null if none was found. */
        @Nullable
        BlockPos besideTarget(BlockPos from, BlockPos target, double reach, double playerDistance) {
            double dx = from.getX() - target.getX();
            double dz = from.getZ() - target.getZ();
            double length = Math.max(1, Math.sqrt(dx * dx + dz * dz));
            double distance = Math.min(reach, length);
            BlockPos side = target.offset((int) (dx / length * distance), 0, (int) (dz / length * distance));
            return findSpot(level, side, 0, 8, players, playerDistance, pos -> true, random);
        }

        /**
         * Picks one from the roster, of a rank {@code ranks} lets through, and brings it in at {@code spot}, tagged.
         * Reinforcements are picked from the garrison roster. Null if nothing fits or the game refused.
         */
        @Nullable
        Entity spawnOne(Roster roster, Job job, IntPredicate ranks, Anchor anchor, String faction, Optional<BlockPos> target, BlockPos spot) {
            return spawnOne(roster, job == Job.REINFORCEMENT ? Job.GARRISON : job, job, ranks, anchor, faction, target, spot);
        }

        /** The same, picking from the roster for {@code pickFor}, as when the leader at home goes raiding. */
        @Nullable
        Entity spawnOne(Roster roster, Job pickFor, Job job, IntPredicate ranks, Anchor anchor, String faction, Optional<BlockPos> target, BlockPos spot) {
            if (left <= 0) return null;
            boolean peaceful = level.getDifficulty() == Difficulty.PEACEFUL;
            Roster.Entry entry = roster.pick(pickFor, anchor.tier(),
                    candidate -> ranks.test(candidate.rank()) && (!peaceful || !isMonster(candidate.id())), random);
            if (entry == null) return null;
            Vec3 position = Vec3.atBottomCenterOf(spot);
            float yaw = random.nextFloat() * 360;
            Entity entity = spawner != null ? spawner.spawn(level, entry.id(), position, yaw) : MobwrightLink.spawn(level, entry.id(), position, yaw);
            if (entity == null) return null;
            Directed directed = new Directed(anchor.id(), job, faction, target, entry.rank());
            entity.setData(ModAttachments.DIRECTED, directed);
            if (entity instanceof Mob mob) {
                if (job != Job.PATROL && job != Job.RAID && job != Job.REINFORCEMENT) mob.setPersistenceRequired();
                if (job == Job.RAID || job == Job.REINFORCEMENT) target.ifPresent(core -> walkTo(mob, core));
            }
            if (job == Job.RAID || job == Job.REINFORCEMENT) target.ifPresent(core -> homeToward(level, entity, core));
            add(anchor.id(), directed);
            left--;
            spawned++;
            return entity;
        }
    }

    // ------------------------------------------------------------------ raiders on their way

    /** Raiders and reinforcements that aren't fighting anyone walk on toward their core. */
    static void steer(ServerLevel level) {
        for (Entity entity : level.getAllEntities()) {
            if (!(entity instanceof Mob mob) || !entity.hasData(ModAttachments.DIRECTED)) continue;
            Directed directed = entity.getData(ModAttachments.DIRECTED);
            boolean walks = directed.job() == Job.RAID || directed.job() == Job.REINFORCEMENT;
            if (!walks || directed.marching() || directed.target().isEmpty() || mob.getTarget() != null) continue;
            walkTo(mob, directed.target().get());
            homeToward(level, mob, directed.target().get());
        }
    }

    /** How far ahead a walking NPC's home is put. Mobwright NPCs jump to a home more than 32 blocks away instead of walking. */
    static final double HOME_STEP = 24;

    /**
     * A Mobwright NPC keeps to its home, so one sent somewhere gets a home on the way: at most {@link #HOME_STEP} blocks
     * ahead toward the core, moved on as it walks, and the core itself once it's close. Ordinary mobs are left alone.
     */
    public static void homeToward(ServerLevel level, Entity entity, BlockPos core) {
        double dx = core.getX() + 0.5 - entity.getX();
        double dz = core.getZ() + 0.5 - entity.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        BlockPos home = core;
        if (distance > HOME_STEP) {
            int x = Mth.floor(entity.getX() + dx / distance * HOME_STEP);
            int z = Mth.floor(entity.getZ() + dz / distance * HOME_STEP);
            if (Floors.hasCeiling(level)) {
                int floor = Floors.floor(level, x, z, entity.getBlockY() - 1, 2);
                home = floor == Floors.NONE ? core : new BlockPos(x, floor + 1, z);
            } else {
                home = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
            }
        }
        MobwrightLink.sendHome(entity, home);
    }

    private static void walkTo(Mob mob, BlockPos core) {
        if (mob.distanceToSqr(Vec3.atCenterOf(core)) > 36) mob.getNavigation().moveTo(core.getX() + 0.5, core.getY(), core.getZ() + 0.5, 1.0);
    }

    // ------------------------------------------------------------------ helpers

    /** The first rank in {@code plan} (highest first) that isn't out yet, or 0 if all are. */
    static int firstMissing(List<Integer> plan, @Nullable int[] out) {
        int[] have = out == null ? new int[Ranks.LEADER + 1] : out.clone();
        for (int rank : plan) {
            if (have[rank] > 0) have[rank]--;
            else return rank;
        }
        return 0;
    }

    public static boolean isMonster(String id) {
        EntityType<?> base = MobwrightLink.baseOf(id);
        return base != null && base.getCategory() == MobCategory.MONSTER;
    }

    private static String key(ServerLevel level, Anchor anchor) {
        return level.dimension().location() + "/" + anchor.id();
    }

    public static double horizontal(BlockPos a, BlockPos b) {
        return Mth.length(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    public static boolean playerNear(List<? extends ServerPlayer> players, Vec3 position, double distance) {
        for (ServerPlayer player : players)
            if (!player.isSpectator() && player.position().distanceToSqr(position) < distance * distance) return true;
        return false;
    }

    /**
     * A spot a mob can stand on, {@code minRadius} to {@code maxRadius} blocks around {@code center} (sideways),
     * where entities are running, at least {@code playerDistance} from every player in {@code players}. Null if none was found
     * in a few tries.
     */
    @Nullable
    public static BlockPos findSpot(ServerLevel level, BlockPos center, double minRadius, double maxRadius,
                             List<? extends ServerPlayer> players, double playerDistance, Predicate<BlockPos> extra, RandomSource random) {
        for (int attempt = 0; attempt < 16; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double radius = minRadius + random.nextDouble() * (maxRadius - minRadius);
            int x = center.getX() + Mth.floor(Math.cos(angle) * radius);
            int z = center.getZ() + Mth.floor(Math.sin(angle) * radius);
            // Only where entities are running: one added elsewhere would sit unseen, and not be counted.
            if (!level.isPositionEntityTicking(new BlockPos(x, center.getY(), z))) continue;
            int top = Math.min(level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), center.getY() + 8);
            BlockPos spot = null;
            for (int y = top; y >= center.getY() - 8; y--) {
                BlockPos pos = new BlockPos(x, y, z);
                if (standable(level, pos)) {
                    spot = pos;
                    break;
                }
            }
            if (spot == null || playerNear(players, Vec3.atBottomCenterOf(spot), playerDistance) || !extra.test(spot)) continue;
            return spot;
        }
        return null;
    }

    static boolean standable(ServerLevel level, BlockPos pos) {
        BlockPos below = pos.below();
        return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP) && open(level, pos) && open(level, pos.above());
    }

    private static boolean open(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getCollisionShape(level, pos).isEmpty() && state.getFluidState().isEmpty();
    }
}
