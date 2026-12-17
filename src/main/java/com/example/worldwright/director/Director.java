package com.example.worldwright.director;

import com.example.worldwright.ModAttachments;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.Sieges;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.link.MobwrightLink;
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
import java.util.function.Predicate;

/**
 * The faction director (M2 design doc, "the faction director"): brings each faction's own mobs and NPCs onto its land.
 * Every pass, around each player:
 * <ul>
 *     <li>anchors with a core keep their guards, and outposts and bigger their residents by day;</li>
 *     <li>the faction that owns the player's cell sends patrols;</li>
 *     <li>anchors near an enemy core send a raiding party at it, now and then;</li>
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

    private Director() {}

    public static boolean canSpawn() {
        return spawner != null || MobwrightLink.isAvailable();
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
        for (ServerLevel level : server.getAllLevels()) {
            if (!Simulation.enabledIn(level) || level.players().isEmpty()) continue;
            if (now % STEER_TICKS == 0) steer(level);
            if (pass && level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING))
                left -= pass(level, level.players(), rules, left);
        }
    }

    @SubscribeEvent
    static void stopped(ServerStoppedEvent event) {
        NEXT_RAID.clear();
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

    /** The most of each job an anchor keeps out. Raids count parties. */
    public static Map<Job, Integer> budgets(Anchor anchor, DirectorRules rules) {
        Map<Job, Integer> budgets = new EnumMap<>(Job.class);
        if (anchor.state() == AnchorState.RUINED) {
            budgets.put(Job.RUIN, anchor.hasCore() ? rules.ruinCount() : 0);
            return budgets;
        }
        float strength = effectiveStrength(anchor);
        budgets.put(Job.GARRISON, anchor.hasCore() ? rules.garrisonBudget(strength) : 0);
        budgets.put(Job.RESIDENT, anchor.hasCore() ? residentBudget(anchor) : 0);
        budgets.put(Job.PATROL, rules.patrolBudget(strength));
        return budgets;
    }

    /** Ticks until an anchor may send raiders again. 0 if it may now. */
    public static long raidWait(ServerLevel level, Anchor anchor) {
        Long next = NEXT_RAID.get(key(level, anchor));
        return next == null ? 0 : Math.max(0, next - level.getGameTime());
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
        Pass pass = new Pass(level, List.of(), rules, job == Job.RAID ? rules.raidPartyMax() : 1);
        if (job == Job.RUIN) {
            if (anchor.state() != AnchorState.RUINED) return anchor.name() + " isn't a ruin";
        } else if (anchor.owner() == null || anchor.state() == AnchorState.RUINED) {
            return anchor.name() + " has no owner";
        }
        if (job == Job.RAID) {
            Anchor target = pass.raidTarget(anchor);
            if (target == null) return "No enemy core within " + (int) rules.raidRange() + " blocks of " + anchor.name();
            List<Entity> party = pass.sendParty(anchor, target, where, 0);
            return party.isEmpty() ? nothingFits(anchor, job) : party;
        }
        Roster roster = job == Job.RUIN ? Rosters.ruins() : Rosters.of(anchor.owner());
        BlockPos spot = findSpot(level, where, 1, 5, List.of(), 0, pos -> true, level.random);
        if (spot == null) return "No room to stand near you";
        Entity entity = pass.spawnOne(roster, job, anchor, job == Job.RUIN ? "" : anchor.owner(), Optional.empty(), spot);
        return entity == null ? nothingFits(anchor, job) : List.of(entity);
    }

    private static String nothingFits(Anchor anchor, Job job) {
        String whose = job == Job.RUIN ? "the ruin roster" : anchor.owner() + "'s roster";
        return "Nothing in " + whose + " does the job " + job.id() + " at a " + anchor.tier().id();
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
        /** Anchors that had their turn at their core this pass, and "patrol:"/"raid:" turns. */
        final Set<String> done = new HashSet<>();
        int left;
        int spawned;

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

        void add(String anchor, Job job) {
            counts.computeIfAbsent(anchor, id -> new EnumMap<>(Job.class)).merge(job, 1, Integer::sum);
        }

        /** Counts what is out. With {@code clean}, also removes what no longer belongs anywhere. */
        void survey(boolean clean) {
            List<Entity> tagged = new ArrayList<>();
            for (Entity entity : level.getAllEntities()) if (entity.hasData(ModAttachments.DIRECTED)) tagged.add(entity);
            for (Entity entity : tagged) {
                Directed directed = entity.getData(ModAttachments.DIRECTED);
                if (!belongs(directed)) {
                    if (clean && (directed.job() == Job.RESIDENT || !playerNear(players, entity.position(), DirectorRules.UNSEEN_DISTANCE)))
                        entity.discard();
                    continue;
                }
                boolean roams = directed.job() == Job.PATROL || directed.job() == Job.RAID;
                if (clean && roams && !playerNear(players, entity.position(), DirectorRules.FORGET_DISTANCE)) {
                    entity.discard();
                    continue;
                }
                add(directed.anchor(), directed.job());
            }
        }

        /** Whether a tagged mob still has a place: its anchor stands, is still its faction's, and a raid's target is still an enemy's. */
        boolean belongs(Directed directed) {
            Anchor anchor = data.anchor(directed.anchor());
            if (anchor == null) return false;
            if (directed.job() == Job.RUIN) return anchor.state() == AnchorState.RUINED;
            if (anchor.state() == AnchorState.RUINED || !directed.faction().equals(anchor.owner())) return false;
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
                if (awake && count(anchor, Job.RUIN) < rules.ruinCount()) nearCore(Rosters.ruins(), Job.RUIN, anchor, "");
                return;
            }
            Faction owner = anchor.owner() == null ? null : registry.get(anchor.owner());
            if (owner == null || Sieges.underSiege(level, anchor)) return;
            Roster roster = Rosters.of(owner.id());
            if (count(anchor, Job.GARRISON) < rules.garrisonBudget(effectiveStrength(anchor))
                    && nearCore(roster, Job.GARRISON, anchor, owner.id()) != null) return;
            if (level.isDay() && count(anchor, Job.RESIDENT) < residentBudget(anchor))
                nearCore(roster, Job.RESIDENT, anchor, owner.id());
        }

        @Nullable
        Entity nearCore(Roster roster, Job job, Anchor anchor, String faction) {
            if (!roster.has(job)) return null;
            BlockPos spot = findSpot(level, anchor.pos(), 3, 12, players, DirectorRules.CORE_PLAYER_DISTANCE, pos -> true, random);
            return spot == null ? null : spawnOne(roster, job, anchor, faction, Optional.empty(), spot);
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
            Roster roster = Rosters.of(owner.id());
            if (!roster.has(Job.PATROL)) return;
            int index = owner.index();
            BlockPos spot = findSpot(level, player.blockPosition(), rules.minPlayerDistance(), rules.minPlayerDistance() + 24,
                    players, rules.minPlayerDistance(), pos -> {
                        Cell there = data.cellAt(pos);
                        return there != null && !there.contested() && there.controller() == index;
                    }, random);
            if (spot != null) spawnOne(roster, Job.PATROL, home, owner.id(), Optional.empty(), spot);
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
            BlockPos start = where;
            if (start == null) {
                double dx = from.pos().getX() - target.pos().getX();
                double dz = from.pos().getZ() - target.pos().getZ();
                double length = Math.max(1, Math.sqrt(dx * dx + dz * dz));
                double reach = Math.min(40, length);
                BlockPos side = target.pos().offset((int) (dx / length * reach), 0, (int) (dz / length * reach));
                start = findSpot(level, side, 0, 8, players, playerDistance, pos -> true, random);
                if (start == null) start = findSpot(level, target.pos(), 32, 56, players, playerDistance, pos -> true, random);
            } else {
                start = findSpot(level, start, 1, 5, List.of(), 0, pos -> true, random);
            }
            if (start == null) return party;
            int size = Math.min(left, rules.partySize(from.strength()));
            Optional<BlockPos> aim = Optional.of(target.pos());
            for (int i = 0; i < size; i++) {
                BlockPos spot = i == 0 ? start : findSpot(level, start, 0, 4, List.of(), 0, pos -> true, random);
                Entity raider = spot == null ? null : spawnOne(roster, Job.RAID, from, from.owner(), aim, spot);
                if (raider != null) party.add(raider);
            }
            return party;
        }

        /** Picks one from the roster and brings it in at {@code spot}, tagged. Null if nothing fits or the game refused. */
        @Nullable
        Entity spawnOne(Roster roster, Job job, Anchor anchor, String faction, Optional<BlockPos> target, BlockPos spot) {
            if (left <= 0) return null;
            boolean peaceful = level.getDifficulty() == Difficulty.PEACEFUL;
            Roster.Entry entry = roster.pick(job, anchor.tier(), candidate -> !peaceful || !isMonster(candidate.id()), random);
            if (entry == null) return null;
            Vec3 position = Vec3.atBottomCenterOf(spot);
            float yaw = random.nextFloat() * 360;
            Entity entity = spawner != null ? spawner.spawn(level, entry.id(), position, yaw) : MobwrightLink.spawn(level, entry.id(), position, yaw);
            if (entity == null) return null;
            entity.setData(ModAttachments.DIRECTED, new Directed(anchor.id(), job, faction, target));
            if (entity instanceof Mob mob) {
                if (job != Job.PATROL && job != Job.RAID) mob.setPersistenceRequired();
                if (job == Job.RAID) target.ifPresent(core -> walkTo(mob, core));
            }
            add(anchor.id(), job);
            left--;
            spawned++;
            return entity;
        }
    }

    // ------------------------------------------------------------------ raiders on their way

    /** Raiders that aren't fighting anyone walk on toward their core. */
    static void steer(ServerLevel level) {
        for (Entity entity : level.getAllEntities()) {
            if (!(entity instanceof Mob mob) || !entity.hasData(ModAttachments.DIRECTED)) continue;
            Directed directed = entity.getData(ModAttachments.DIRECTED);
            if (directed.job() != Job.RAID || directed.target().isEmpty() || mob.getTarget() != null) continue;
            walkTo(mob, directed.target().get());
        }
    }

    private static void walkTo(Mob mob, BlockPos core) {
        if (mob.distanceToSqr(Vec3.atCenterOf(core)) > 36) mob.getNavigation().moveTo(core.getX() + 0.5, core.getY(), core.getZ() + 0.5, 1.0);
    }

    // ------------------------------------------------------------------ helpers

    static boolean isMonster(String id) {
        EntityType<?> base = MobwrightLink.baseOf(id);
        return base != null && base.getCategory() == MobCategory.MONSTER;
    }

    private static String key(ServerLevel level, Anchor anchor) {
        return level.dimension().location() + "/" + anchor.id();
    }

    static double horizontal(BlockPos a, BlockPos b) {
        return Mth.length(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    static boolean playerNear(List<? extends ServerPlayer> players, Vec3 position, double distance) {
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
    static BlockPos findSpot(ServerLevel level, BlockPos center, double minRadius, double maxRadius,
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
