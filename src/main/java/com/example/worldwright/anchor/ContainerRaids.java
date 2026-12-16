package com.example.worldwright.anchor;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.faction.Pledges;
import com.example.worldwright.link.MobwrightLink;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The in-world raid: an enemy of an anchor's owner opens a container near its core, takes items out and closes it.
 * Comparing what the container holds when it is opened and when it is closed tells whether anything was taken.
 * An anchor that is already raided isn't raided again until it recovers.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class ContainerRaids {
    /** Players with a container open near an enemy core: where it is, which anchor, and how many items it held. */
    private record Looting(ServerLevel level, BlockPos pos, String anchor, int items, long tick, boolean opened) {}

    private static final Map<UUID, Looting> LOOTING = new HashMap<>();

    private ContainerRaids() {}

    @SubscribeEvent
    static void clicked(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getLevel() instanceof ServerLevel level)) return;
        LOOTING.remove(player.getUUID());
        ConflictRules rules = ConflictRules.current();
        if (!rules.containerRaids() || !Simulation.enabledIn(level)) return;
        Container container = container(level, event.getPos());
        if (container == null) return;
        Anchor anchor = enemyAnchorNear(level, event.getPos(), player, rules.raidRadius());
        if (anchor == null) return;
        LOOTING.put(player.getUUID(), new Looting(level, event.getPos().immutable(), anchor.id(), count(container), level.getGameTime(), false));
    }

    /** Only a menu that opens right after the click belongs to that container. */
    @SubscribeEvent
    static void opened(PlayerContainerEvent.Open event) {
        Looting looting = LOOTING.get(event.getEntity().getUUID());
        if (looting == null) return;
        if (looting.level().getGameTime() - looting.tick() > 2) LOOTING.remove(event.getEntity().getUUID());
        else LOOTING.put(event.getEntity().getUUID(), new Looting(looting.level(), looting.pos(), looting.anchor(), looting.items(), looting.tick(), true));
    }

    @SubscribeEvent
    static void closed(PlayerContainerEvent.Close event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Looting looting = LOOTING.remove(player.getUUID());
        if (looting == null || !looting.opened()) return;
        Container container = container(looting.level(), looting.pos());
        if (container == null || count(container) >= looting.items()) return;
        raid(looting.level(), player, looting.anchor());
    }

    @SubscribeEvent
    static void loggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        LOOTING.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    static void stopped(ServerStoppedEvent event) {
        LOOTING.clear();
    }

    /** Raids the anchor for the player, unless it is already raided or no longer an enemy's. */
    static void raid(ServerLevel level, ServerPlayer player, String anchorId) {
        Anchor anchor = TerritoryData.get(level).anchor(anchorId);
        if (anchor == null || anchor.state() == AnchorState.RAIDED || anchor.state() == AnchorState.RUINED) return;
        Faction pledge = Pledges.of(player);
        Faction owner = anchor.owner() == null ? null : FactionRegistry.get(level.getServer()).get(anchor.owner());
        // The raider's faction, if they side with an enemy; a player hostile to a Mobwright faction raids for no one.
        Faction raider = pledge != null && owner != null && pledge.isEnemyOf(owner) ? pledge : null;
        try {
            Conflicts.raid(level, anchor, raider, Pledges.cause(player));
            player.displayClientMessage(Component.literal("You raided " + anchor.name() + ": its hold on the land weakens for a while")
                    .withStyle(ChatFormatting.GOLD), true);
        } catch (Conflicts.ConflictException e) {
            WorldwrightMod.LOGGER.debug("Container raid of {} not done: {}", anchorId, e.getMessage());
        }
    }

    /**
     * The nearest active anchor with a core within {@code radius} whose owner is the player's enemy: an enemy of the
     * faction they side with, or a Mobwright faction that is hostile to them.
     */
    @Nullable
    static Anchor enemyAnchorNear(ServerLevel level, BlockPos pos, ServerPlayer player, double radius) {
        FactionRegistry registry = FactionRegistry.get(level.getServer());
        Faction pledge = Pledges.of(player);
        Anchor nearest = null;
        double best = radius * radius;
        for (Anchor anchor : TerritoryData.get(level).anchors()) {
            if (!anchor.hasCore() || anchor.owner() == null || anchor.state() == AnchorState.RUINED) continue;
            double distance = anchor.pos().distSqr(pos);
            if (distance > best) continue;
            Faction owner = registry.get(anchor.owner());
            if (owner == null || !isEnemy(player, pledge, owner)) continue;
            nearest = anchor;
            best = distance;
        }
        return nearest;
    }

    private static boolean isEnemy(ServerPlayer player, @Nullable Faction pledge, Faction owner) {
        if (pledge == owner) return false;
        if (pledge != null && pledge.isEnemyOf(owner)) return true;
        return "HOSTILE".equals(MobwrightLink.standing(player, owner));
    }

    /** The container at a block; both halves of a double chest. */
    @Nullable
    private static Container container(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock chest) return ChestBlock.getContainer(chest, state, level, pos, true);
        return level.getBlockEntity(pos) instanceof Container container ? container : null;
    }

    private static int count(Container container) {
        int items = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) items += container.getItem(slot).getCount();
        return items;
    }
}
