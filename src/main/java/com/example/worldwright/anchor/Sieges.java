package com.example.worldwright.anchor;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.faction.Pledges;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.example.worldwright.WorldwrightConfig;
import com.example.worldwright.link.MobwrightLink;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Capturing an anchor by holding its area: attackers of an enemy faction stand within the capture radius of its core,
 * with no defender of the owner there, for the capture time. A boss bar shows how far along it is.
 * Defenders in the area pause it; when the attackers leave, it starts over.
 *
 * Players take part by their pledge. With Mobwright installed, its mobs and NPCs take part for their own faction.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class Sieges {
    /** Checked once a second. */
    static final int STEP = 20;

    /** Ongoing sieges, by dimension and anchor id. */
    private static final Map<String, Siege> SIEGES = new HashMap<>();

    private Sieges() {}

    /** One siege of one anchor. */
    public static final class Siege {
        @Nullable
        private String faction;
        private int ticks;
        @Nullable
        private ServerBossEvent bar;
        /** The owner under siege, and players who stood in to defend it, for their reward if the siege fails. */
        @Nullable
        private String owner;
        private final Set<UUID> defenders = new HashSet<>();

        @Nullable public String faction() { return faction; }
        public int ticks() { return ticks; }

        /**
         * One step of the siege.
         *
         * @param leader   the attacking faction with the most fighters in the area, or null if there are none
         * @param defended whether a defender is in the area too
         * @return true when the capture is complete
         */
        public boolean advance(@Nullable String leader, boolean defended, int step, int needed) {
            if (leader == null) {
                faction = null;
                ticks = 0;
                return false;
            }
            if (!leader.equals(faction)) {
                // A different attacker starts over.
                faction = leader;
                ticks = 0;
            }
            if (!defended) ticks = Math.min(needed, ticks + step);
            return ticks >= needed;
        }
    }

    /** Whether attackers are in an anchor's area right now. */
    public static boolean underSiege(ServerLevel level, Anchor anchor) {
        Siege siege = SIEGES.get(level.dimension().location() + "/" + anchor.id());
        return siege != null && siege.faction() != null;
    }

    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.overworld() == null || server.getTickCount() % STEP != 0) return;
        ConflictRules rules = ConflictRules.current();
        FactionRegistry registry = FactionRegistry.get(server);
        Map<String, Siege> seen = new HashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            if (!Simulation.enabledIn(level) || level.players().isEmpty()) continue;
            for (Anchor anchor : new ArrayList<>(TerritoryData.get(level).anchors())) {
                String key = level.dimension().location() + "/" + anchor.id();
                Siege siege = SIEGES.get(key);
                step(level, anchor, siege == null ? new Siege() : siege, key, registry, rules, seen);
            }
        }
        // Sieges that no longer have anyone around end, and their bars go away.
        for (Iterator<Map.Entry<String, Siege>> it = SIEGES.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Siege> entry = it.next();
            if (!seen.containsKey(entry.getKey())) {
                hideBar(entry.getValue());
                failed(server, entry.getValue());
                it.remove();
            }
        }
        SIEGES.putAll(seen);
    }

    /** One step for one anchor. An anchor still under siege afterwards goes into {@code seen}. Returns whether it did. */
    private static boolean step(ServerLevel level, Anchor anchor, Siege siege, String key, FactionRegistry registry,
                                ConflictRules rules, Map<String, Siege> seen) {
        if (!anchor.hasCore() || anchor.owner() == null || anchor.state() == AnchorState.RUINED || !level.isLoaded(anchor.pos())) return false;
        Faction owner = registry.get(anchor.owner());
        if (owner == null) return false;

        double radiusSqr = rules.captureRadius() * rules.captureRadius();
        Map<Faction, List<LivingEntity>> attackers = new LinkedHashMap<>();
        boolean defended = false;
        List<ServerPlayer> watching = new ArrayList<>();
        List<ServerPlayer> defenders = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (player.isSpectator() || !player.isAlive()) continue;
            double distance = player.distanceToSqr(anchor.pos().getCenter());
            if (distance <= radiusSqr * 4) watching.add(player);
            if (distance > radiusSqr) continue;
            Faction pledge = Pledges.of(player);
            if (pledge == owner) {
                defended = true;
                defenders.add(player);
            } else if (pledge != null && pledge.isEnemyOf(owner) && rules.playersCanCapture())
                attackers.computeIfAbsent(pledge, f -> new ArrayList<>()).add(player);
        }
        // Mobwright mobs and NPCs fight for their own faction.
        if (MobwrightLink.isAvailable()) {
            AABB area = new AABB(anchor.pos()).inflate(rules.captureRadius());
            for (LivingEntity mob : level.getEntitiesOfClass(LivingEntity.class, area,
                    e -> !(e instanceof Player) && e.isAlive() && e.distanceToSqr(anchor.pos().getCenter()) <= radiusSqr)) {
                Faction side = MobwrightLink.factionOf(mob, registry);
                if (side == owner) defended = true;
                else if (side != null && side.isEnemyOf(owner)) attackers.computeIfAbsent(side, f -> new ArrayList<>()).add(mob);
            }
        }
        if (attackers.isEmpty()) return false;

        long now = level.getGameTime();
        if (anchor.cooldownUntil() != Anchor.NONE && now < anchor.cooldownUntil()) {
            long minutes = (anchor.cooldownUntil() - now + 1199) / 1200;
            for (List<LivingEntity> group : attackers.values()) for (LivingEntity fighter : group)
                if (fighter instanceof ServerPlayer player) player.displayClientMessage(Component.literal(anchor.name() + " was captured recently; try again in " + minutes + " minute(s)")
                        .withStyle(ChatFormatting.GRAY), true);
            return false;
        }

        Faction leader = null;
        for (Map.Entry<Faction, List<LivingEntity>> entry : attackers.entrySet()) {
            if (leader == null || entry.getValue().size() > attackers.get(leader).size()) leader = entry.getKey();
        }
        boolean done = siege.advance(leader.id(), defended, STEP, rules.captureTicks());
        siege.owner = owner.id();
        for (ServerPlayer player : defenders) siege.defenders.add(player.getUUID());
        if (done) {
            hideBar(siege);
            siege.defenders.clear(); // they lost: no reward
            try {
                Conflicts.capture(level, anchor, leader, cause(attackers.get(leader)));
                Component message = Component.literal(anchor.name() + " was captured by ").append(leader.displayName());
                for (ServerPlayer player : watching) player.displayClientMessage(message, false);
            } catch (Conflicts.ConflictException e) {
                WorldwrightMod.LOGGER.warn("Siege of {} could not finish: {}", anchor.id(), e.getMessage());
            }
            return false;
        }
        showBar(siege, anchor, leader, defended, rules, watching);
        seen.put(key, siege);
        return true;
    }

    /** A player who took part, if any; otherwise the mob that did: "npc:&lt;entity type&gt;#&lt;its name&gt;". */
    private static String cause(List<LivingEntity> fighters) {
        for (LivingEntity fighter : fighters) if (fighter instanceof Player player) return Pledges.cause(player);
        LivingEntity mob = fighters.getFirst();
        return "npc:" + BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()) + "#" + mob.getName().getString();
    }

    /** A siege that ended without a capture: the players who defended earn reputation with the owner. */
    private static void failed(MinecraftServer server, Siege siege) {
        if (siege.owner == null || siege.ticks() == 0 && siege.defenders.isEmpty()) return;
        Faction owner = FactionRegistry.get(server).get(siege.owner);
        if (owner == null) return;
        int amount = MobwrightLink.reputation(WorldwrightConfig.DEFEND_REPUTATION);
        for (UUID id : siege.defenders) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null) MobwrightLink.changeReputation(player, owner, amount);
        }
    }

    private static void showBar(Siege siege, Anchor anchor, Faction attacker, boolean defended, ConflictRules rules, List<ServerPlayer> watching) {
        Component title = defended
                ? Component.literal(anchor.name() + " is defended").withStyle(ChatFormatting.YELLOW)
                : Component.literal("Capturing " + anchor.name() + " for ").append(attacker.displayName());
        if (siege.bar == null) siege.bar = new ServerBossEvent(title, BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.NOTCHED_10);
        siege.bar.setName(title);
        siege.bar.setColor(defended ? BossEvent.BossBarColor.YELLOW : BossEvent.BossBarColor.RED);
        siege.bar.setProgress(Math.min(1, siege.ticks() / (float) rules.captureTicks()));
        for (ServerPlayer player : new ArrayList<>(siege.bar.getPlayers())) if (!watching.contains(player)) siege.bar.removePlayer(player);
        for (ServerPlayer player : watching) siege.bar.addPlayer(player);
    }

    private static void hideBar(Siege siege) {
        if (siege.bar != null) {
            siege.bar.removeAllPlayers();
            siege.bar = null;
        }
    }

    @SubscribeEvent
    static void stopped(ServerStoppedEvent event) {
        SIEGES.values().forEach(Sieges::hideBar);
        SIEGES.clear();
    }
}
