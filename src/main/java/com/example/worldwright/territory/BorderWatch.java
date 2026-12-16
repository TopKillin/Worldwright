package com.example.worldwright.territory;

import com.example.worldwright.WorldwrightConfig;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.network.CellsPayload;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Watches which cell each player is in. Crossing into land with a different owner shows a title, and players with
 * the border overlay on get the cells around them whenever they move to a new cell, and every few seconds while
 * borders shift.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class BorderWatch {
    /** How often players are checked. */
    static final int STEP = 10;
    /** How often players with the overlay on get fresh cells even if they stand still. */
    static final int REFRESH = 100;

    private record Where(String dimension, long cell, int key) {}

    private static final Map<UUID, Where> WHERE = new HashMap<>();
    private static final Set<UUID> OVERLAY = new HashSet<>();

    private BorderWatch() {}

    public static boolean overlayOn(ServerPlayer player) {
        return OVERLAY.contains(player.getUUID());
    }

    /** Turns the overlay on or off for a player, and sends what it needs right away. */
    public static void setOverlay(ServerPlayer player, boolean on) {
        if (on) {
            OVERLAY.add(player.getUUID());
            send(player);
        } else {
            OVERLAY.remove(player.getUUID());
            PacketDistributor.sendToPlayer(player, CellsPayload.off());
        }
    }

    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        int tick = server.getTickCount();
        if (server.overworld() == null || tick % STEP != 0) return;
        FactionRegistry registry = FactionRegistry.get(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ServerLevel level = player.serverLevel();
            if (!Simulation.enabledIn(level)) {
                if (WHERE.remove(player.getUUID()) != null && overlayOn(player)) PacketDistributor.sendToPlayer(player, CellsPayload.off());
                continue;
            }
            TerritoryData data = TerritoryData.get(level);
            long cell = data.cellOf(player.blockPosition());
            Cell here = data.cell(cell);
            int key = Borders.key(here);
            String dimension = level.dimension().location().toString();
            Where before = WHERE.put(player.getUUID(), new Where(dimension, cell, key));

            boolean moved = before == null || before.cell() != cell || !before.dimension().equals(dimension);
            // No title on joining or changing dimension: only for walking across a border.
            if (before != null && before.dimension().equals(dimension) && before.key() != key && titlesOn())
                title(player, Borders.title(here, registry));
            if (overlayOn(player) && (moved || tick % REFRESH == 0)) send(player, data, registry, cell);
        }
    }

    private static boolean titlesOn() {
        return !WorldwrightConfig.SPEC.isLoaded() || WorldwrightConfig.BORDER_TITLES.get();
    }

    private static void title(ServerPlayer player, Component text) {
        player.connection.send(new ClientboundSetTitlesAnimationPacket(5, 40, 10));
        player.connection.send(new ClientboundSetTitleTextPacket(Component.empty()));
        player.connection.send(new ClientboundSetSubtitleTextPacket(text));
    }

    private static void send(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!Simulation.enabledIn(level)) {
            PacketDistributor.sendToPlayer(player, CellsPayload.off());
            return;
        }
        TerritoryData data = TerritoryData.get(level);
        send(player, data, FactionRegistry.get(player.server), data.cellOf(player.blockPosition()));
    }

    private static void send(ServerPlayer player, TerritoryData data, FactionRegistry registry, long cell) {
        PacketDistributor.sendToPlayer(player, Borders.around(data, registry, cell));
    }

    @SubscribeEvent
    static void loggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        WHERE.remove(event.getEntity().getUUID());
        OVERLAY.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    static void stopped(ServerStoppedEvent event) {
        WHERE.clear();
        OVERLAY.clear();
    }
}
