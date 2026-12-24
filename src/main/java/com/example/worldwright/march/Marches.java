package com.example.worldwright.march;

import com.example.worldwright.ModAttachments;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.director.Directed;
import com.example.worldwright.director.Director;
import com.example.worldwright.director.DirectorRules;
import com.example.worldwright.director.Job;
import com.example.worldwright.director.Ranks;
import com.example.worldwright.director.Rosters;
import com.example.worldwright.expansion.DragonWait;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.structure.Floors;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Moves the groups factions send ({@link March}). Once a second each one gets on with its way: as data where nobody is
 * near, and as the very mobs and NPCs it is made of near players. Who dies there is gone from the group, and what is
 * left walks on when the players leave. A raid that arrives with nobody near is decided by numbers ({@link #battle}).
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class Marches {
    /** Each point of a group costs its home this much strength, given back for those who return. */
    public static final float STRENGTH_PER_POINT = Ranks.STRENGTH_PER_REINFORCEMENT;
    /** Members in the world have arrived this close to an anchor. */
    static final double ARRIVED = 10;
    /** Members in the world are sent on this far at a time: ordinary mobs can't find a way much farther. */
    static final double STEP = 12;
    /** Ticks raiders in the world try to take an anchor before they go home. */
    static final int GIVE_UP = 12000;
    /** Ticks an unseen raid waits for players to leave the place, when it can't take shape there. */
    static final int WAIT = 1200;
    /** Ticks without getting any nearer after which a group is stuck, and how close a player may not be to move it on unseen. */
    static final int STUCK = 600;
    static final double STUCK_UNSEEN = 48;
    /** Ticks a member keeps to a way around before it looks ahead again. */
    static final int DETOUR = 100;

    private Marches() {}

    // ------------------------------------------------------------------ ticking

    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        // Once a second, not on the ticks the other systems use. The world stands still while nobody plays.
        if (server.overworld() == null || server.getTickCount() % 20 != 7 || server.getPlayerList().getPlayers().isEmpty()) return;
        MarchRules rules = MarchRules.current();
        if (!rules.enabled() || !DirectorRules.current().enabled() || !Director.canSpawn()) return;
        for (ServerLevel level : server.getAllLevels()) {
            if (!Simulation.enabledIn(level)) continue;
            step(level, level.players(), rules);
            if (level.getDifficulty() != Difficulty.PEACEFUL && !DragonWait.waits(level)) orders(level, rules);
        }
    }

    /** The factions whose turn it is decide whether to send a group. Their turns are spread out over the time between. */
    private static void orders(ServerLevel level, MarchRules rules) {
        long second = level.getGameTime() / 20;
        for (Faction faction : List.copyOf(FactionRegistry.get(level.getServer()).all()))
            if ((second + faction.index() * 37L) % rules.orderSeconds() == 0) Orders.give(level, faction, rules, null);
    }

    // ------------------------------------------------------------------ sending

    /** Sends a group on an order: its home pays for it, and it starts out unseen at home. */
    static March send(ServerLevel level, Faction faction, Orders.Order order) {
        MarchData marches = MarchData.get(level);
        TerritoryData data = TerritoryData.get(level);
        March march = new March(marches.newId(), faction.id(), order.kind(), order.from().id(), order.to().id(), order.from().pos());
        march.members.addAll(order.members());
        march.cargo = order.cargo();
        march.nearestAt = level.getGameTime();
        data.setStrength(order.from(), order.from().strength() - order.cost());
        if (order.kind() == March.Kind.RAID) Director.raidSent(level, order.from());
        if (march.hasLeader()) Director.leaderLeaves(level, faction.id());
        marches.add(march);
        WorldwrightMod.LOGGER.debug("{} sends {} ({}) from {} to {}", faction.id(), march.id, march.kind.id(), order.from().name(), order.to().name());
        return march;
    }

    // ------------------------------------------------------------------ one second

    /** One second for every march in this dimension, with these players in it. */
    static void step(ServerLevel level, List<? extends ServerPlayer> players, MarchRules rules) {
        MarchData marches = MarchData.get(level);
        boolean mayAppear = level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING) && !DragonWait.waits(level);
        for (March march : marches.all()) {
            // One group a second takes shape, so several never come at once.
            if (step(level, march, players, rules, mayAppear)) mayAppear = false;
            marches.setDirty();
        }
    }

    /** Returns whether it took shape in the world. */
    private static boolean step(ServerLevel level, March march, List<? extends ServerPlayer> players, MarchRules rules, boolean mayAppear) {
        MarchData marches = MarchData.get(level);
        FactionRegistry registry = FactionRegistry.get(level.getServer());
        Faction faction = registry.get(march.faction);
        Anchor goal = faction == null ? null : goal(level, march, faction, registry);
        if (goal == null || march.members.isEmpty()) {
            // All dead, or no home left. Any still in the world leave once nobody sees them.
            marches.remove(march);
            return false;
        }
        boolean appeared = false;
        if (march.seen()) {
            walk(level, march, goal, players);
        } else {
            double dx = goal.pos().getX() + 0.5 - march.x, dz = goal.pos().getZ() + 0.5 - march.z;
            double distance = Math.sqrt(dx * dx + dz * dz), part = distance <= rules.speed() ? 1 : rules.speed() / distance;
            march.x += dx * part;
            march.y += (goal.pos().getY() - march.y) * part;
            march.z += dz * part;
            if (mayAppear && level.getGameTime() >= march.hiddenUntil && near(players, march, MarchRules.APPEAR_DISTANCE))
                appeared = appear(level, march, goal, players);
        }
        double left = Mth.length(goal.pos().getX() + 0.5 - march.x, goal.pos().getZ() + 0.5 - march.z);
        if (left <= (march.seen() ? ARRIVED : 0.5)) arrived(level, march, goal, faction, players, rules);
        return appeared;
    }

    /**
     * The anchor it is going to now. An errand that lost its point turns back; a group whose home fell goes to its
     * faction's nearest other anchor. Null if there is none.
     */
    @Nullable
    private static Anchor goal(ServerLevel level, March march, Faction faction, FactionRegistry registry) {
        TerritoryData data = TerritoryData.get(level);
        if (!march.returning) {
            Anchor target = data.anchor(march.target);
            boolean stands = target != null && target.owner() != null && target.state() != AnchorState.RUINED;
            boolean own = stands && faction.id().equals(target.owner());
            Faction owner = stands ? registry.get(target.owner()) : null;
            if (stands && (march.kind == March.Kind.RAID ? !own && owner != null && faction.isEnemyOf(owner) : own)) return target;
            march.turnBack();
        }
        Anchor home = data.anchor(march.home);
        if (home != null && faction.id().equals(home.owner()) && home.state() != AnchorState.RUINED) return home;
        Anchor nearest = data.anchors().stream()
                .filter(anchor -> faction.id().equals(anchor.owner()) && anchor.state() != AnchorState.RUINED)
                .min(Comparator.comparingDouble(anchor -> Mth.length(anchor.pos().getX() - march.x, anchor.pos().getZ() - march.z))).orElse(null);
        if (nearest != null) march.home = nearest.id();
        return nearest;
    }

    private static void arrived(ServerLevel level, March march, Anchor goal, Faction faction, List<? extends ServerPlayer> players, MarchRules rules) {
        TerritoryData data = TerritoryData.get(level);
        if (march.returning || march.kind == March.Kind.HELP || march.kind == March.Kind.SUPPLY) {
            // They join the anchor. Members in the world are leftovers now, and leave once nobody sees them.
            for (March.Member member : march.members) {
                // But the leader is about to be at the seat again, and there is only one.
                Entity leader = member.rank == Ranks.LEADER && member.entity != null ? level.getEntity(member.entity) : null;
                if (leader != null) leader.discard();
            }
            data.setStrength(goal, goal.strength() + march.points() * STRENGTH_PER_POINT + march.cargo);
            MarchData.get(level).remove(march);
            return;
        }
        if (march.kind == March.Kind.PATROL) {
            march.turnBack();
            return;
        }
        long now = level.getGameTime();
        if (march.arrivedAt < 0) march.arrivedAt = now;
        if (march.seen()) {
            // The siege itself is fought out in the world.
            if (now - march.arrivedAt > GIVE_UP) march.turnBack();
        } else if (near(players, march, MarchRules.APPEAR_DISTANCE)) {
            // Nothing is decided by numbers in front of a player. If there's no way to take shape here, they give up.
            if (now - march.arrivedAt > WAIT) march.turnBack();
        } else {
            battle(level, march, goal, faction, rules, level.random);
            march.turnBack();
        }
    }

    // ------------------------------------------------------------------ unseen battles

    /** The chance that this much attacking force beats this much defence: even forces win half the time. */
    static double chance(double attack, double defence) {
        double a = attack * attack, d = defence * defence;
        return a + d == 0 ? 0 : a / (a + d);
    }

    /** What defends an anchor, in points: the guards it keeps, and at least 1. */
    static double defence(ServerLevel level, Anchor anchor) {
        int guards = anchor.owner() == null ? 0
                : Ranks.cost(Director.guardPlan(anchor, Rosters.of(anchor.owner()), DirectorRules.current()));
        return Math.max(1, guards);
    }

    /**
     * A raid nobody sees. A win raids the anchor, or captures one that was raided already or would have nothing left,
     * unless a player placed it or it is its faction's last. Either way some of the attackers die, more on a loss.
     */
    static boolean battle(ServerLevel level, March march, Anchor target, Faction faction, MarchRules rules, RandomSource random) {
        double attack = march.force(), defence = defence(level, target);
        boolean won = random.nextDouble() < chance(attack, defence);
        double deaths = won ? Math.min(0.75, 0.5 * defence / attack) : 0.75;
        for (March.Member member : List.copyOf(march.members)) {
            // The leader is hard to kill.
            if (random.nextDouble() >= (member.rank == Ranks.LEADER ? deaths / 3 : deaths)) continue;
            march.members.remove(member);
            if (member.rank == Ranks.LEADER) Director.leaderDied(level, faction.id());
        }
        TerritoryData data = TerritoryData.get(level);
        if (!won) {
            data.setStrength(target, Math.max(Math.min(target.strength(), 1), target.strength() - (float) attack / 2));
            return false;
        }
        boolean weak = target.state() == AnchorState.RAIDED
                || target.strength() <= com.example.worldwright.anchor.ConflictRules.current().raidStrengthLoss();
        boolean cooling = target.cooldownUntil() != Anchor.NONE && level.getGameTime() < target.cooldownUntil();
        try {
            if (rules.unseenCaptures() && weak && !cooling && !placedByPlayer(target) && !last(data, target))
                Conflicts.capture(level, target, faction, Chronicle.SIM);
            else Conflicts.raid(level, target, faction, Chronicle.SIM);
        } catch (Conflicts.ConflictException e) {
            WorldwrightMod.LOGGER.warn("{} could not finish its raid: {}", march.id, e.getMessage());
        }
        return true;
    }

    /** It has a core that Worldwright didn't put there. */
    static boolean placedByPlayer(Anchor anchor) {
        return anchor.hasCore() && anchor.builtTier() == null && !anchor.bare();
    }

    private static boolean last(TerritoryData data, Anchor anchor) {
        return data.anchors().stream().noneMatch(other -> other != anchor && other.state() != AnchorState.RUINED
                && anchor.owner() != null && anchor.owner().equals(other.owner()));
    }

    // ------------------------------------------------------------------ in the world

    /** Its members come into the world around where it is, all with a new tag. False if there is no room for any. */
    static boolean appear(ServerLevel level, March march, Anchor goal, List<? extends ServerPlayer> players) {
        BlockPos center = march.pos();
        if (!level.isPositionEntityTicking(center)) return false;
        center = ground(level, center.getX(), center.getZ(), center.getY());
        double away = DirectorRules.current().minPlayerDistance();
        BlockPos start = Director.findSpot(level, center, 0, 8, players, away, pos -> true, level.random);
        if (start == null) start = Director.findSpot(level, center, 8, 40, players, away, pos -> true, level.random);
        if (start == null) return false;
        march.tag = UUID.randomUUID().toString();
        boolean peaceful = level.getDifficulty() == Difficulty.PEACEFUL;
        int came = 0;
        for (March.Member member : march.members) {
            member.entity = null;
            if (peaceful && Director.isMonster(member.id)) continue;
            BlockPos spot = came == 0 ? start : Director.findSpot(level, start, 0, 4, List.of(), 0, pos -> true, level.random);
            Entity entity = spot == null ? null : Director.spawnUntagged(level, member.id, Vec3.atBottomCenterOf(spot), level.random.nextFloat() * 360);
            if (entity == null) continue;
            Job job = march.kind == March.Kind.RAID ? Job.RAID : Job.PATROL;
            entity.setData(ModAttachments.DIRECTED, new Directed(march.home, job, march.faction, Optional.of(goal.pos()), member.rank, march.tag));
            if (entity instanceof LivingEntity living) living.setHealth(Math.max(1, living.getMaxHealth() * member.health));
            // They leave when their march does, not when the game thinks nobody needs them.
            if (entity instanceof Mob mob) mob.setPersistenceRequired();
            member.entity = entity.getUUID();
            came++;
        }
        if (came == 0) {
            march.tag = null;
            march.hiddenUntil = level.getGameTime() + 200;
            return false;
        }
        march.x = start.getX() + 0.5;
        march.y = start.getY();
        march.z = start.getZ() + 0.5;
        march.nearest = Double.MAX_VALUE;
        march.nearestAt = level.getGameTime();
        return true;
    }

    /** Its members leave the world, remembering how hurt they are. The dead are gone from the group already. */
    static void fade(ServerLevel level, March march) {
        for (March.Member member : march.members) {
            Entity entity = member.entity == null ? null : level.getEntity(member.entity);
            member.entity = null;
            if (entity == null) continue;
            if (entity instanceof LivingEntity living) member.health = Mth.clamp(living.getHealth() / living.getMaxHealth(), 0.01f, 1);
            entity.discard();
        }
        // Any in chunks that aren't loaded still carry the old tag, and don't come back with them.
        march.tag = null;
    }

    /** A second in the world: the group is where its first member is. */
    private static void walk(ServerLevel level, March march, Anchor goal, List<? extends ServerPlayer> players) {
        List<Entity> out = new ArrayList<>();
        for (March.Member member : march.members) {
            Entity entity = member.entity == null ? null : level.getEntity(member.entity);
            if (entity != null && entity.isAlive()) out.add(entity);
        }
        if (out.isEmpty()) {
            fade(level, march);
            return;
        }
        Entity first = out.getFirst();
        march.x = first.getX();
        march.y = first.getY();
        march.z = first.getZ();
        if (out.stream().noneMatch(entity -> Director.playerNear(players, entity.position(), MarchRules.FADE_DISTANCE))) {
            fade(level, march);
            return;
        }
        long now = level.getGameTime();
        double distance = Mth.length(goal.pos().getX() + 0.5 - march.x, goal.pos().getZ() + 0.5 - march.z);
        boolean fighting = out.stream().anyMatch(entity -> entity instanceof Mob mob && mob.getTarget() != null);
        if (distance < march.nearest - 4 || distance <= ARRIVED || fighting) {
            march.nearest = Math.min(march.nearest, distance);
            march.nearestAt = now;
        } else if (now - march.nearestAt > STUCK
                && out.stream().noneMatch(entity -> Director.playerNear(players, entity.position(), STUCK_UNSEEN))) {
            // In a hole, or behind a river. They find a way around while nobody looks.
            fade(level, march);
            march.hiddenUntil = now + 400;
            return;
        }
        if (now / 20 % 2 != 0) return;
        for (March.Member member : march.members) {
            if (member.entity == null || !(level.getEntity(member.entity) instanceof Mob mob) || !mob.isAlive() || mob.getTarget() != null) continue;
            if (now < member.detourUntil && !mob.getNavigation().isDone()) continue;
            member.detourUntil = send(level, mob, goal.pos()) ? now + DETOUR : 0;
            Director.homeToward(level, mob, goal.pos());
        }
    }

    /**
     * Sends a mob a step toward a far place. Mobs hardly ever find a way all the way to a spot at the end of their
     * sight, so of the ways it finds, a little to either side too, it takes the one that ends nearest to the place.
     * If none gets it anywhere, such as under low branches or behind a wall, it takes a way around, sideways or back.
     *
     * @return whether it took a way around
     */
    static boolean send(ServerLevel level, Mob mob, BlockPos to) {
        double x = to.getX() + 0.5, z = to.getZ() + 0.5;
        double distance = Mth.length(x - mob.getX(), z - mob.getZ());
        if (distance < 6) return false;
        if (distance <= STEP + 2) {
            mob.getNavigation().moveTo(x, to.getY(), z, 1);
            return false;
        }
        double ahead = Math.atan2(z - mob.getZ(), x - mob.getX());
        Path best = null;
        double left = distance;
        for (int turn : new int[]{0, 35, -35, 70, -70}) {
            Path path = way(level, mob, ahead + Math.toRadians(turn));
            if (path == null) continue;
            Node end = path.getEndNode();
            double after = Mth.length(x - end.x - 0.5, z - end.z - 0.5);
            if (after < left) {
                best = path;
                left = after;
            }
            // Good enough: most of a whole step.
            if (distance - left > STEP * 0.6) break;
        }
        if (distance - left >= 2) {
            mob.getNavigation().moveTo(best, 1);
            return false;
        }
        // To one side, by chance, so it doesn't try the same way for ever.
        int side = mob.getRandom().nextBoolean() ? 1 : -1;
        double farthest = 1;
        for (int turn : new int[]{100, 140, 180, -140, -100}) {
            Path path = way(level, mob, ahead + Math.toRadians(turn * side));
            if (path == null) continue;
            Node end = path.getEndNode();
            double far = Mth.length(end.x + 0.5 - mob.getX(), end.z + 0.5 - mob.getZ());
            if (far > farthest) {
                best = path;
                farthest = far;
            }
            if (farthest > STEP * 0.6) break;
        }
        if (best != null) mob.getNavigation().moveTo(best, 1);
        return farthest > 1;
    }

    /** The way it finds toward the ground a step away in this direction, perhaps not all the way. Null if none. */
    @Nullable
    private static Path way(ServerLevel level, Mob mob, double angle) {
        int x = Mth.floor(mob.getX() + Math.cos(angle) * STEP), z = Mth.floor(mob.getZ() + Math.sin(angle) * STEP);
        if (!level.isLoaded(new BlockPos(x, mob.getBlockY(), z))) return null;
        Path path = mob.getNavigation().createPath(ground(level, x, z, mob.getBlockY()), 1);
        return path == null || path.getEndNode() == null ? null : path;
    }

    /** The open block above the ground in a loaded column: under a ceiling, on the floor nearest {@code near}. */
    private static BlockPos ground(ServerLevel level, int x, int z, int near) {
        if (!Floors.hasCeiling(level)) return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
        int floor = Floors.floor(level, x, z, near - 1, 2);
        return new BlockPos(x, floor == Floors.NONE ? near : floor + 1, z);
    }

    private static boolean near(List<? extends ServerPlayer> players, March march, double distance) {
        for (ServerPlayer player : players)
            if (!player.isSpectator() && Mth.length(player.getX() - march.x, player.getZ() - march.z) < distance) return true;
        return false;
    }

    /** Whoever dies is gone from the group for good. */
    @SubscribeEvent
    static void died(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level) || !event.getEntity().hasData(ModAttachments.DIRECTED)) return;
        Directed directed = event.getEntity().getData(ModAttachments.DIRECTED);
        March march = directed.marching() ? MarchData.get(level).byTag(directed.march()) : null;
        if (march == null) return;
        UUID dead = event.getEntity().getUUID();
        if (march.members.removeIf(member -> dead.equals(member.entity))) MarchData.get(level).setDirty();
    }

    /** A member saved with its chunk while its group went on without it doesn't come back: it would be there twice. */
    @SubscribeEvent
    static void joined(EntityJoinLevelEvent event) {
        if (!event.loadedFromDisk() || !(event.getLevel() instanceof ServerLevel level) || !event.getEntity().hasData(ModAttachments.DIRECTED)) return;
        Directed directed = event.getEntity().getData(ModAttachments.DIRECTED);
        if (directed.marching() && MarchData.get(level).byTag(directed.march()) == null) event.setCanceled(true);
    }
}
