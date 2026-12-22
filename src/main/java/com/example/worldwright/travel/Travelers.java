package com.example.worldwright.travel;

import com.example.worldwright.ModAttachments;
import com.example.worldwright.WorldwrightConfig;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.director.Director;
import com.example.worldwright.director.Rosters;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.link.MobwrightLink;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Travelers: now and then one comes by a player, wanders near them for a while and moves on. Talking to one gives a few
 * rumours about anchors around the player, freshest news first, and each anchor heard about shows on the player's
 * /ww map. A player hears nothing twice unless something new happened there. Travelers are Mobwright NPCs that belong to
 * no faction, so there are none without Mobwright.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class Travelers {
    /** How often visits and departures are looked at. */
    static final int CHECK_TICKS = 100;
    /** A traveler comes this far from its player... */
    static final double MIN_DISTANCE = 16, MAX_DISTANCE = 32;
    /** ...and none comes while another is this close. */
    static final double ANOTHER_NEAR = 96;
    /** A traveler whose time is up waits to leave until no player is this close, unless it's very late. */
    static final double SEEN_DISTANCE = 24;
    static final long LATE_TICKS = 6000;
    static final long DAY = 24000;
    private static final String[] DIRECTIONS = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};

    /** The settings from the server config, durations in ticks. */
    public record Rules(boolean enabled, String npc, long everyTicks, long stayTicks, int rumours, double range, long newsTicks) {
        public static Rules current() {
            return new Rules(WorldwrightConfig.TRAVELERS.get(), WorldwrightConfig.TRAVELER_NPC.get(),
                    Math.round(WorldwrightConfig.TRAVELER_EVERY_DAYS.get() * DAY), Math.round(WorldwrightConfig.TRAVELER_STAY_MINUTES.get() * 1200),
                    WorldwrightConfig.TRAVELER_RUMOURS.get(), WorldwrightConfig.TRAVELER_RANGE.get(),
                    Math.round(WorldwrightConfig.TRAVELER_NEWS_DAYS.get() * DAY));
        }
    }

    static final String README = """
            Travelers: now and then one comes by a player and tells them rumours about anchors nearby.
            Settings are in the server config, under [travelers].

            A traveler is a Mobwright NPC, so there are none without Mobwright. Worldwright answers when a
            player talks to one, so it needs no dialog. It should belong to no faction, so that nobody
            attacks it for its side.

            To use the suggested one, copy worldwright_traveler.yml from this folder into
            config/mobwright/npcs/ and run /mobwright reload. To use your own NPC, set
            [travelers] npc to its id.

            /ww director traveler brings one to you now, to try it.
            """;

    static final String EXAMPLE = """
            # A traveler for Worldwright. Copy this file into config/mobwright/npcs/ and run /mobwright reload.
            # Worldwright answers when a player talks to a traveler, so it needs no dialog here.
            # It belongs to no faction, so nobody attacks it for its side.

            worldwright_traveler:
              name: "&eTraveler"
              title: "&7Brings news from the road"
              equipment: { hand: stick, head: leather_helmet, chest: leather_chestplate }
            """;

    private Travelers() {}

    /** Writes the readme and the suggested NPC file, if they aren't there. */
    @SubscribeEvent
    static void started(ServerStartedEvent event) {
        Path folder = Rosters.folder().resolve("travelers");
        try {
            Files.createDirectories(folder);
            Path readme = folder.resolve("README.txt"), example = folder.resolve("worldwright_traveler.yml");
            if (!Files.exists(readme)) Files.writeString(readme, README, StandardCharsets.UTF_8);
            if (!Files.exists(example)) Files.writeString(example, EXAMPLE, StandardCharsets.UTF_8);
        } catch (IOException e) {
            WorldwrightMod.LOGGER.warn("Couldn't write the travelers' example files to {}", folder, e);
        }
    }

    // ------------------------------------------------------------------ coming and going

    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.overworld() == null || server.getTickCount() % CHECK_TICKS != 0) return;
        Rules rules = Rules.current();
        for (ServerLevel level : server.getAllLevels()) {
            leave(level, level.players());
            if (!rules.enabled() || !Simulation.enabledIn(level) || !Director.canSpawn(rules.npc())) continue;
            for (ServerPlayer player : level.players()) visit(level, player, rules);
        }
    }

    /** Sends a traveler to the player if one is due, there is news for them and none is near already. */
    static void visit(ServerLevel level, ServerPlayer player, Rules rules) {
        if (player.isSpectator() || !player.isAlive()) return;
        long now = level.getGameTime();
        Rumours rumours = player.getData(ModAttachments.RUMOURS);
        if (rumours.nextVisit() == 0) {
            // A new player: the first one comes after the usual wait.
            player.setData(ModAttachments.RUMOURS, rumours.withNextVisit(now + wait(level, rules)));
            return;
        }
        if (now < rumours.nextVisit()) return;
        player.setData(ModAttachments.RUMOURS, rumours.withNextVisit(now + wait(level, rules)));
        if (nearby(level, player.position(), ANOTHER_NEAR) != null || rumours(level, player, rules).isEmpty()) return;
        summon(level, player, rules);
    }

    private static long wait(ServerLevel level, Rules rules) {
        return Math.round(rules.everyTicks() * (0.75 + level.random.nextDouble() * 0.5));
    }

    /** Brings a traveler in near the player now. Null if it can't: no Mobwright NPC to use, or nowhere to stand. */
    @Nullable
    public static Entity summon(ServerLevel level, ServerPlayer player, Rules rules) {
        if (!Director.canSpawn(rules.npc())) return null;
        BlockPos spot = Director.findSpot(level, player.blockPosition(), MIN_DISTANCE, MAX_DISTANCE, List.of(player), MIN_DISTANCE / 2,
                pos -> true, level.random);
        if (spot == null) return null;
        Entity traveler = Director.spawnUntagged(level, rules.npc(), Vec3.atBottomCenterOf(spot), level.random.nextFloat() * 360);
        if (traveler == null) return null;
        traveler.setData(ModAttachments.TRAVELER, level.getGameTime() + rules.stayTicks());
        if (traveler instanceof Mob mob) mob.setPersistenceRequired();
        MobwrightLink.sendHome(traveler, spot);
        WorldwrightMod.LOGGER.debug("A traveler came by {} at {}", player.getGameProfile().getName(), spot.toShortString());
        return traveler;
    }

    /** Travelers whose time is up leave once nobody is watching, or when they're very late. */
    static void leave(ServerLevel level, List<? extends ServerPlayer> players) {
        long now = level.getGameTime();
        List<Entity> leaving = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (!entity.isAlive() || !entity.hasData(ModAttachments.TRAVELER)) continue;
            long leaveAt = entity.getData(ModAttachments.TRAVELER);
            if (now < leaveAt) continue;
            boolean watched = false;
            for (ServerPlayer player : players)
                watched |= !player.isSpectator() && player.distanceToSqr(entity) < SEEN_DISTANCE * SEEN_DISTANCE;
            if (!watched || now >= leaveAt + LATE_TICKS) leaving.add(entity);
        }
        for (Entity entity : leaving) {
            level.sendParticles(ParticleTypes.POOF, entity.getX(), entity.getY() + 1, entity.getZ(), 12, 0.3, 0.6, 0.3, 0.02);
            entity.discard();
        }
    }

    @Nullable
    static Entity nearby(ServerLevel level, Vec3 position, double distance) {
        List<Entity> found = level.getEntities((Entity) null, new AABB(position, position).inflate(distance),
                entity -> entity.isAlive() && entity.hasData(ModAttachments.TRAVELER));
        return found.isEmpty() ? null : found.getFirst();
    }

    // ------------------------------------------------------------------ talking

    @SubscribeEvent(priority = EventPriority.HIGH)
    static void talk(PlayerInteractEvent.EntityInteract event) {
        Entity target = event.getTarget();
        if (!target.hasData(ModAttachments.TRAVELER)) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!(event.getEntity() instanceof ServerPlayer player) || !(target.level() instanceof ServerLevel level)) return;
        for (Component line : talk(level, player, target, Rules.current())) player.sendSystemMessage(line);
    }

    /** What the traveler says to the player. The anchors told are remembered as heard. */
    public static List<Component> talk(ServerLevel level, ServerPlayer player, Entity traveler, Rules rules) {
        List<Rumour> rumours = rumours(level, player, rules);
        List<Component> lines = new ArrayList<>();
        MutableComponent speaker = Component.literal("").append(traveler.getDisplayName()).append(": ");
        if (rumours.isEmpty()) {
            lines.add(speaker.append(Component.literal("That's all I've heard on the road. Safe travels.").withStyle(ChatFormatting.ITALIC)));
            return lines;
        }
        lines.add(speaker.append(Component.literal("Word on the road...").withStyle(ChatFormatting.ITALIC)));
        FactionRegistry registry = FactionRegistry.get(level.getServer());
        String dimension = level.dimension().location().toString();
        Rumours heard = player.getData(ModAttachments.RUMOURS);
        long now = level.getGameTime();
        for (Rumour rumour : rumours.subList(0, Math.min(rules.rumours(), rumours.size()))) {
            lines.add(Component.literal(" - ").withStyle(ChatFormatting.GRAY).append(describe(rumour, registry, now)));
            heard = heard.hear(dimension, rumour.anchor().id(), now);
        }
        player.setData(ModAttachments.RUMOURS, heard);
        lines.add(Component.literal("(Marked on your /ww map.)").withStyle(ChatFormatting.DARK_GRAY));
        return lines;
    }

    // ------------------------------------------------------------------ rumours

    /**
     * Something worth telling about one anchor.
     *
     * @param news     what happened there lately, or null if nothing did
     * @param distance blocks from the player, sideways
     * @param bearing  which way it lies from the player
     */
    public record Rumour(Anchor anchor, @Nullable News.Item news, double distance, String bearing) {}

    /**
     * What the player hasn't heard yet about the anchors around them, best first: news, newest first, then anchors they
     * never heard of, nearest first. An anchor they already heard of is told again only if something happened there
     * since; a ruin only while its fall is news.
     */
    public static List<Rumour> rumours(ServerLevel level, ServerPlayer player, Rules rules) {
        TerritoryData data = TerritoryData.get(level);
        News news = News.get(level);
        Rumours heard = player.getData(ModAttachments.RUMOURS);
        String dimension = level.dimension().location().toString();
        long now = level.getGameTime();
        List<Rumour> found = new ArrayList<>();
        for (Anchor anchor : data.anchors()) {
            double dx = anchor.pos().getX() + 0.5 - player.getX(), dz = anchor.pos().getZ() + 0.5 - player.getZ();
            double distance = Math.sqrt(dx * dx + dz * dz);
            if (distance > rules.range()) continue;
            News.Item item = news.latest(anchor.id());
            if (item != null && now - item.tick() > rules.newsTicks()) item = null;
            if (anchor.state() == AnchorState.RUINED && item == null) continue;
            long heardAt = heard.heardAt(dimension, anchor.id());
            boolean new_ = heardAt < 0 || item != null && item.tick() > heardAt;
            if (!new_) continue;
            found.add(new Rumour(anchor, item, distance, bearing(dx, dz)));
        }
        found.sort(Comparator.<Rumour>comparingLong(rumour -> rumour.news() == null ? Long.MAX_VALUE : -rumour.news().tick())
                .thenComparingDouble(Rumour::distance));
        return found;
    }

    /** "north-east": which way something lies, from a step east ({@code dx}) and south ({@code dz}). */
    static String bearing(double dx, double dz) {
        double degrees = Math.toDegrees(Math.atan2(dx, -dz));
        return DIRECTIONS[Math.floorMod(Math.round(degrees / 45), 8)];
    }

    /** "Ashford Camp, a camp of the Bandits, about 300 blocks north-east. Founded yesterday." */
    public static Component describe(Rumour rumour, FactionRegistry registry, long now) {
        Anchor anchor = rumour.anchor();
        MutableComponent text = Component.literal("");
        Faction owner = anchor.owner() == null ? null : registry.get(anchor.owner());
        if (anchor.state() == AnchorState.RUINED || owner == null) {
            text.append("The ruins of " + anchor.name() + ", ");
        } else {
            text.append(Component.literal(anchor.name()).withStyle(ChatFormatting.WHITE))
                    .append(", " + article(anchor.tier()) + " " + anchor.tier().displayName().toLowerCase(Locale.ROOT) + " of ")
                    .append(owner.displayName()).append(", ");
        }
        text.append(rumour.distance() < 128 ? "close by" : "about " + Math.round(rumour.distance() / 50) * 50 + " blocks " + rumour.bearing());
        text.append(".");
        if (rumour.news() != null) {
            text.append(" ").append(Component.literal(event(rumour.news(), anchor, registry) + " " + ago(now - rumour.news().tick()) + ".")
                    .withStyle(ChatFormatting.YELLOW));
        }
        return text.withStyle(ChatFormatting.GRAY);
    }

    static String event(News.Item item, Anchor anchor, FactionRegistry registry) {
        String by = name(registry, item.faction()), from = name(registry, item.from());
        return switch (item.type()) {
            case Chronicle.FOUND -> "Founded";
            case Chronicle.UPGRADE -> "Grew into " + article(anchor.tier()) + " " + anchor.tier().displayName().toLowerCase(Locale.ROOT);
            case Chronicle.RAID -> "Raided" + (by == null ? "" : " by " + by);
            case Chronicle.CAPTURE -> "Taken" + (by == null ? "" : " by " + by) + (from == null ? "" : " from " + from);
            case Chronicle.RAZE -> "Ruined" + (by == null ? "" : " by " + by);
            case Chronicle.RECLAIM -> "Rebuilt from ruins" + (by == null ? "" : " by " + by);
            default -> "Changed";
        };
    }

    @Nullable
    private static String name(FactionRegistry registry, String id) {
        if (id.isEmpty()) return null;
        Faction faction = registry.get(id);
        return faction == null ? null : faction.name();
    }

    private static String article(AnchorTier tier) {
        return tier == AnchorTier.OUTPOST ? "an" : "a";
    }

    static String ago(long ticks) {
        long days = Mth.floor(ticks / (double) DAY);
        if (days <= 0) return "today";
        if (days == 1) return "yesterday";
        return days + " days ago";
    }
}
