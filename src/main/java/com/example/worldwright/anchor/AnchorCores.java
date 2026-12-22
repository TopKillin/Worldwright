package com.example.worldwright.anchor;

import com.example.worldwright.ModBlocks;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.faction.Pledges;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Anchors with a real core block: founding by placing one, razing or taking it back by breaking it,
 * rebuilding a ruin by using a core on it, and noticing cores that disappeared some other way.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class AnchorCores {
    /** Anchors whose core went missing while their chunk was unloaded, waiting to be razed on the next tick. */
    private static final Set<Missing> MISSING = new LinkedHashSet<>();
    /** Paper anchors with a core whose chunk just loaded, waiting for their core to be put right on the next tick. */
    private static final Set<Missing> TO_BUILD = new LinkedHashSet<>();
    /** "cause" in the chronicle when a core was destroyed without a player breaking it (explosions, other mods). */
    public static final String DESTROYED = "destroyed";
    /** "cause" in the chronicle when a core was found missing as its chunk loaded. */
    public static final String VANISHED = "missing";

    private record Missing(ResourceKey<Level> dimension, BlockPos pos) {}

    private AnchorCores() {}

    // ------------------------------------------------------------------ placing

    @SubscribeEvent
    static void placed(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getPlacedBlock().getBlock() instanceof AnchorCoreBlock core)) return;
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof Player player)) return;
        ItemStack stack = heldCore(player, core);
        String problem = found(level, event.getPos(), player, core.tier(), stack);
        if (problem != null) {
            event.setCanceled(true);
            player.displayClientMessage(Component.literal(problem).withStyle(ChatFormatting.RED), true);
        }
    }

    /**
     * Founds an anchor for the player's pledged faction at a core that was just placed.
     * Returns why it can't be, or null when it worked. A renamed core item names the anchor.
     */
    @Nullable
    public static String found(ServerLevel level, BlockPos pos, Player player, AnchorTier tier, ItemStack stack) {
        if (!Simulation.enabledIn(level)) return "Territory is off in this dimension";
        Faction faction = Pledges.of(player);
        if (faction == null) return "Pledge to a faction first: /ww pledge <faction>";
        String refusal = Pledges.refusal(player, faction);
        if (refusal != null) return refusal;
        String name = stack.has(DataComponents.CUSTOM_NAME) ? stack.getHoverName().getString() : AnchorNames.defaultName(level, pos, tier);
        try {
            Anchor anchor = Conflicts.found(level, pos, name, faction, tier, true, Pledges.cause(player));
            player.displayClientMessage(Component.literal("Founded " + anchor.name() + " for ").append(faction.displayName()), true);
            return null;
        } catch (Conflicts.ConflictException e) {
            return e.getMessage();
        }
    }

    /** The core item the player is placing with, from either hand. */
    private static ItemStack heldCore(Player player, AnchorCoreBlock core) {
        for (ItemStack stack : List.of(player.getMainHandItem(), player.getOffhandItem())) {
            if (stack.getItem() instanceof BlockItem item && item.getBlock() == core) return stack;
        }
        return ItemStack.EMPTY;
    }

    // ------------------------------------------------------------------ breaking

    @SubscribeEvent
    static void broken(BlockEvent.BreakEvent event) {
        if (!(event.getState().getBlock() instanceof AnchorCoreBlock)) return;
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (broken(level, event.getPos(), event.getPlayer())) event.setCanceled(true);
    }

    /**
     * A player broke a core. Someone of the owning faction takes it down and gets the core back.
     * Anyone else razes it: the core becomes a ruined core and drops nothing. Returns true when razed
     * (the break must then be cancelled, because the block was already replaced).
     */
    public static boolean broken(ServerLevel level, BlockPos pos, Player player) {
        Anchor anchor = TerritoryData.get(level).anchorAt(pos);
        if (anchor == null || anchor.state() == AnchorState.RUINED) return false;
        Faction pledge = Pledges.of(player);
        if (pledge != null && pledge.id().equals(anchor.owner())) {
            Conflicts.remove(level, anchor, Pledges.cause(player));
            player.displayClientMessage(Component.literal("Took down " + anchor.name()), true);
            return false;
        }
        try {
            Conflicts.raze(level, anchor, pledge, Pledges.cause(player));
        } catch (Conflicts.ConflictException e) {
            return false;
        }
        level.setBlock(pos, ModBlocks.RUINED_CORE.get().defaultBlockState(), Block.UPDATE_ALL);
        player.displayClientMessage(Component.literal("Razed " + anchor.name()), true);
        return true;
    }

    /** The core is gone for another reason (an explosion, another mod): the anchor becomes a ruin without a block. */
    static void coreRemoved(ServerLevel level, BlockPos pos, BlockState newState) {
        if (newState.getBlock() instanceof AnchorCoreBlock || newState.getBlock() instanceof RuinedCoreBlock) return;
        Anchor anchor = TerritoryData.get(level).anchorAt(pos);
        if (anchor == null || !anchor.hasCore() || anchor.state() == AnchorState.RUINED) return;
        try {
            Conflicts.raze(level, anchor, null, DESTROYED);
        } catch (Conflicts.ConflictException ignored) {
            // Already a ruin.
        }
    }

    // ------------------------------------------------------------------ reclaiming

    /**
     * Uses a core item on a ruined core: the ruin is rebuilt for the player's pledged faction, keeping its old tier.
     * Returns the message for the player; {@code success} says whether the item was used up.
     */
    public record Reclaim(boolean success, Component message) {}

    public static Reclaim reclaim(ServerLevel level, BlockPos pos, Player player, ItemStack stack) {
        Anchor anchor = TerritoryData.get(level).anchorAt(pos);
        if (anchor == null || anchor.state() != AnchorState.RUINED)
            return new Reclaim(false, Component.literal("These ruins hold no memory of an anchor"));
        Faction faction = Pledges.of(player);
        if (faction == null) return new Reclaim(false, Component.literal("Pledge to a faction first: /ww pledge <faction>"));
        String refusal = Pledges.refusal(player, faction);
        if (refusal != null) return new Reclaim(false, Component.literal(refusal));
        try {
            Conflicts.reclaim(level, anchor, faction, Pledges.cause(player));
        } catch (Conflicts.ConflictException e) {
            return new Reclaim(false, Component.literal(e.getMessage()));
        }
        if (!player.getAbilities().instabuild) stack.shrink(1);
        level.setBlock(pos, ModBlocks.CORES.get(anchor.tier()).get().defaultBlockState(), Block.UPDATE_ALL);
        return new Reclaim(true, Component.literal("Reclaimed " + anchor.name() + " for ").append(faction.displayName()));
    }

    // ------------------------------------------------------------------ looking at it

    /** "Fort Ashfall: Fortress of Ashen Empire, strength 55/100, active", for right-clicking a core. */
    public static Component describe(ServerLevel level, BlockPos pos) {
        Anchor anchor = TerritoryData.get(level).anchorAt(pos);
        if (anchor == null) return Component.literal("This core holds no anchor").withStyle(ChatFormatting.GRAY);
        Faction owner = anchor.owner() == null ? null : FactionRegistry.get(level.getServer()).get(anchor.owner());
        MutableComponent text = Component.literal(anchor.name() + ": " + anchor.tier().displayName());
        if (owner != null) text.append(" of ").append(owner.displayName());
        return text.append(Component.literal(", strength " + Math.round(anchor.strength()) + "/" + Math.round(anchor.tier().maxStrength)
                + ", " + anchor.state().id()).withStyle(ChatFormatting.GRAY));
    }

    // ------------------------------------------------------------------ cores that vanished while unloaded

    @SubscribeEvent
    static void chunkLoaded(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getChunk() instanceof LevelChunk chunk)) return;
        if (level.getServer().overworld() == null) return;
        ChunkPos chunkPos = chunk.getPos();
        for (Anchor anchor : TerritoryData.get(level).anchors()) {
            if (anchor.paper()) {
                // Worldwright's own structures are built by Structures; this is for players' cores.
                if (anchor.hasCore() && anchor.builtTier() == null && new ChunkPos(anchor.pos()).equals(chunkPos))
                    TO_BUILD.add(new Missing(level.dimension(), anchor.pos()));
                continue;
            }
            if (!anchor.hasCore() || anchor.state() == AnchorState.RUINED || !new ChunkPos(anchor.pos()).equals(chunkPos)) continue;
            if (!(chunk.getBlockState(anchor.pos()).getBlock() instanceof AnchorCoreBlock)) {
                MISSING.add(new Missing(level.dimension(), anchor.pos()));
            }
        }
    }

    /** Raze them outside of chunk loading, where it's safe to change things. */
    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (!TO_BUILD.isEmpty()) {
            List<Missing> work = new ArrayList<>(TO_BUILD);
            TO_BUILD.clear();
            for (Missing paper : work) {
                ServerLevel level = server.getLevel(paper.dimension());
                Anchor anchor = level == null ? null : TerritoryData.get(level).anchorAt(paper.pos());
                if (anchor != null && anchor.paper()) buildCore(level, anchor);
            }
        }
        if (MISSING.isEmpty()) return;
        List<Missing> work = new ArrayList<>(MISSING);
        MISSING.clear();
        for (Missing missing : work) {
            ServerLevel level = server.getLevel(missing.dimension());
            if (level == null || !level.isLoaded(missing.pos())) continue;
            if (level.getBlockState(missing.pos()).getBlock() instanceof AnchorCoreBlock) continue;
            Anchor anchor = TerritoryData.get(level).anchorAt(missing.pos());
            if (anchor == null || anchor.state() == AnchorState.RUINED) continue;
            try {
                Conflicts.raze(level, anchor, null, VANISHED);
            } catch (Conflicts.ConflictException ignored) {
                // Already a ruin.
            }
        }
    }

    // ------------------------------------------------------------------ paper anchors with a core

    /**
     * Puts the core of a paper anchor right, if its chunk is loaded: a ruined core that a faction reclaimed, or the core
     * of an anchor that went up a tier, becomes the core of its tier, and the anchor is no longer paper. If its core is
     * gone, it has none any more, and stays paper until its structure is built; but a bare anchor (beside an End city)
     * gets a new core where it stands. Returns whether the core was put right.
     */
    public static boolean buildCore(ServerLevel level, Anchor anchor) {
        if (!anchor.paper() || !anchor.hasCore() || anchor.builtTier() != null || !level.isLoaded(anchor.pos())) return false;
        TerritoryData data = TerritoryData.get(level);
        Block block = level.getBlockState(anchor.pos()).getBlock();
        if (!(block instanceof AnchorCoreBlock) && !(block instanceof RuinedCoreBlock) && !anchor.bare()) {
            data.setHasCore(anchor, false);
            return false;
        }
        // A bare anchor's core is put in place the first time: there is nothing else to build.
        Block core = ModBlocks.CORES.get(anchor.tier()).get();
        if (block != core) level.setBlock(anchor.pos(), core.defaultBlockState(), Block.UPDATE_ALL);
        data.setPaper(anchor, false);
        return true;
    }

    @SubscribeEvent
    static void stopped(ServerStoppedEvent event) {
        TO_BUILD.clear();
        MISSING.clear();
    }
}
