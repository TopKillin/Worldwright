package com.example.worldwright.structure;

import com.example.worldwright.ModBlocks;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorCoreBlock;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.RuinedCoreBlock;
import com.example.worldwright.expansion.FactionSettings;
import com.example.worldwright.expansion.FactionSettingsFiles;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BannerBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the structures of paper anchors once all their chunks are loaded: the first structure of a new anchor, a
 * bigger one after an upgrade, and the missing blocks of a ruin a faction reclaimed. Players' own anchors, with a core
 * they placed, are left to {@code AnchorCores}.
 * <p>
 * A first structure goes where its anchor is, or up to {@link #MAX_SHIFT} blocks away where there is room: no player's
 * build in its way, little water and not too steep. The anchor moves with it. With no room anywhere near, the anchor
 * stays paper and is tried again later. Later structures grow where the first one stands, and leave out any block that
 * would go where a player built something.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class Structures {
    /** How far a first structure may move to find room. */
    public static final int MAX_SHIFT = 16;
    private static final int SHIFT_STEP = 4;
    /** Heights more than this above or below the core count as steep... */
    static final int STEEP = 4;
    /** ...and a site with more than a fifth of its columns steep, or any further than this, has no room. */
    static final int CLIFF = 12;
    /** How long to wait before looking for room again where there was none: five minutes. */
    static final long RETRY_TICKS = 6000;
    /** Blocks beyond the structure that are looked at too. */
    static final int MARGIN = 4;
    /** How deep under the floor the ground is filled in. */
    static final int FILL_DEPTH = 12;
    /** Trees are cut down this far above what a structure clears, so no trunk is left hanging. */
    static final int TREE_TOPS = 24;

    public enum Result { BUILT, NOT_LOADED, NO_ROOM, NOT_OURS }

    /** Anchors with no room for their structure, and when to look again. */
    private static final Map<String, Long> NO_ROOM = new HashMap<>();

    private Structures() {}

    // ------------------------------------------------------------------ when

    /** Every two seconds, at most one structure, so building never holds the server up for long. */
    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 40 != 15) return;
        for (ServerLevel level : server.getAllLevels()) {
            if (!Simulation.enabledIn(level)) continue;
            for (Anchor anchor : List.copyOf(TerritoryData.get(level).anchors())) {
                if (!waiting(anchor)) continue;
                Long retry = NO_ROOM.get(anchor.id());
                if (retry != null && level.getGameTime() < retry) continue;
                Result result = build(level, anchor);
                if (result == Result.NOT_LOADED) continue;
                if (result == Result.NO_ROOM) NO_ROOM.put(anchor.id(), level.getGameTime() + RETRY_TICKS);
                else NO_ROOM.remove(anchor.id());
                return;
            }
        }
    }

    @SubscribeEvent
    static void stopped(ServerStoppedEvent event) {
        NO_ROOM.clear();
    }

    /** A paper anchor of a faction whose structure is Worldwright's to build. */
    public static boolean waiting(Anchor anchor) {
        return anchor.paper() && anchor.owner() != null && anchor.state() != AnchorState.RUINED && ours(anchor);
    }

    /** Worldwright built it, or will: it has no core a player placed, and doesn't stand beside an End city. */
    public static boolean ours(Anchor anchor) {
        return !anchor.bare() && (anchor.builtTier() != null || !anchor.hasCore());
    }

    // ------------------------------------------------------------------ what

    /** What one anchor's structure is made of: the shipped layers, or a faction's template. */
    record Design(AnchorTier tier, List<AnchorTier> layers, Map<AnchorTier, Plan> plans, @Nullable StructureTemplate template,
                  BlockPos templateCore, int radius) {
        /** The shipped layers for this tier: all of them up to it, but the capital's keep stands where the camp was. */
        static List<AnchorTier> layers(AnchorTier tier) {
            List<AnchorTier> layers = new ArrayList<>();
            for (AnchorTier layer : AnchorTier.values()) {
                if (layer.ordinal() > tier.ordinal()) break;
                if (layer == AnchorTier.CAMP && tier == AnchorTier.CAPITAL) continue;
                layers.add(layer);
            }
            return layers;
        }
    }

    static Design design(ServerLevel level, AnchorTier tier, FactionSettings settings, Layouts.Style style) {
        Map<AnchorTier, Plan> plans = new HashMap<>();
        for (AnchorTier layer : AnchorTier.values()) plans.put(layer, Layouts.layer(layer, style));
        StructureTemplate template = template(level, settings.structures().get(tier));
        if (template != null) {
            BlockPos core = templateCore(template);
            Vec3i size = template.getSize();
            int radius = Math.max(Math.max(core.getX(), size.getX() - 1 - core.getX()), Math.max(core.getZ(), size.getZ() - 1 - core.getZ()));
            return new Design(tier, List.of(), plans, template, core, radius);
        }
        return new Design(tier, Design.layers(tier), plans, null, BlockPos.ZERO, Layouts.radius(tier));
    }

    @Nullable
    private static StructureTemplate template(ServerLevel level, @Nullable ResourceLocation id) {
        if (id == null) return null;
        StructureTemplate template = level.getStructureManager().get(id).orElse(null);
        if (template == null || template.getSize().equals(Vec3i.ZERO)) {
            WorldwrightMod.LOGGER.warn("No structure template {}: building Worldwright's own instead", id);
            return null;
        }
        return template;
    }

    /** Where in a template the core goes: its first core block, or the middle of its bottom layer. */
    static BlockPos templateCore(StructureTemplate template) {
        for (var core : ModBlocks.CORES.values()) {
            var found = template.filterBlocks(BlockPos.ZERO, new StructurePlaceSettings(), core.get());
            if (!found.isEmpty()) return found.getFirst().pos();
        }
        Vec3i size = template.getSize();
        return new BlockPos(size.getX() / 2, 0, size.getZ() / 2);
    }

    // ------------------------------------------------------------------ building

    /** Builds the anchor's structure now, if its chunks are loaded. */
    public static Result build(ServerLevel level, Anchor anchor) {
        if (!ours(anchor) || anchor.owner() == null) return Result.NOT_OURS;
        Faction faction = FactionRegistry.get(level.getServer()).get(anchor.owner());
        if (faction == null) return Result.NOT_OURS;
        FactionSettings settings = FactionSettingsFiles.of(faction.id());
        Design design = design(level, anchor.tier(), settings, Layouts.Style.of(faction.color(), Layouts.Materials.in(level.dimension())));
        boolean first = anchor.builtTier() == null;
        // A margin, because telling trees from placed logs looks at their leaves.
        if (!loaded(level, anchor.pos(), design.radius() + (first ? MAX_SHIFT : 0) + MARGIN)) return Result.NOT_LOADED;

        TerritoryData data = TerritoryData.get(level);
        BlockPos center = anchor.pos();
        if (first) {
            center = room(level, anchor.pos(), design.radius());
            if (center == null || !data.moveAnchor(anchor, center)) return Result.NO_ROOM;
        }
        // What stood here before that Worldwright may build over: its shipped layers, and an earlier template.
        Mine mine = new Mine(level, center, design.plans(), first ? null : earlierTemplate(level, settings, anchor.builtTier(), center));
        AnchorTier builtBefore = anchor.builtTier();
        Set<BlockPos> placed = new LinkedHashSet<>();
        if (design.template() != null) {
            buildTemplate(level, design, center, mine, placed);
        } else {
            for (AnchorTier layer : design.layers()) {
                if (builtBefore == null || layer.ordinal() > builtBefore.ordinal()) {
                    for (Plan.Ring ring : design.plans().get(layer).rings()) clear(level, center, ring);
                }
            }
            for (AnchorTier layer : design.layers()) place(level, center, design.plans().get(layer), mine, placed);
            if (design.tier() == AnchorTier.CAPITAL) takeDownCamp(level, center, design.plans(), placed);
        }
        BlockState core = ModBlocks.CORES.get(anchor.tier()).get().defaultBlockState();
        if (mine.mayReplace(center, level.getBlockState(center))) {
            level.setBlock(center, core, Block.UPDATE_ALL);
            placed.add(center);
        }
        settle(level, placed);
        data.setHasCore(anchor, level.getBlockState(center).getBlock() instanceof AnchorCoreBlock);
        data.setBuiltTier(anchor, anchor.tier());
        data.setPaper(anchor, false);
        WorldwrightMod.LOGGER.info("Built {} ({} of {}) at {}", anchor.name(), anchor.tier().id(), faction.id(), center.toShortString());
        return Result.BUILT;
    }

    /** Whether every chunk within {@code radius} blocks of the position is loaded. */
    static boolean loaded(ServerLevel level, BlockPos pos, int radius) {
        for (int cx = (pos.getX() - radius) >> 4; cx <= (pos.getX() + radius) >> 4; cx++) {
            for (int cz = (pos.getZ() - radius) >> 4; cz <= (pos.getZ() + radius) >> 4; cz++) {
                if (!level.hasChunk(cx, cz)) return false;
            }
        }
        return true;
    }

    /** The bounds of the template the faction built at this tier, if it built one. */
    @Nullable
    private static Bounds earlierTemplate(ServerLevel level, FactionSettings settings, @Nullable AnchorTier tier, BlockPos center) {
        if (tier == null) return null;
        StructureTemplate template = template(level, settings.structures().get(tier));
        if (template == null) return null;
        BlockPos origin = center.subtract(templateCore(template));
        Vec3i size = template.getSize();
        return new Bounds(origin, origin.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1));
    }

    record Bounds(BlockPos min, BlockPos max) {
        boolean contains(BlockPos pos) {
            return pos.getX() >= min.getX() && pos.getX() <= max.getX() && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                    && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
        }
    }

    /**
     * Which blocks Worldwright may build over: natural ones, its own core, and its own earlier blocks (any block a
     * shipped layer has at that spot, of any faction's color, or anything inside a template it built).
     */
    static final class Mine {
        private final ServerLevel level;
        private final BlockPos center;
        private final Map<BlockPos, Set<Object>> kinds = new HashMap<>();
        @Nullable private final Bounds template;

        Mine(ServerLevel level, BlockPos center, Map<AnchorTier, Plan> plans, @Nullable Bounds template) {
            this.level = level;
            this.center = center;
            this.template = template;
            for (Plan plan : plans.values()) {
                plan.blocks().forEach((rel, state) -> kinds.computeIfAbsent(rel, k -> new HashSet<>()).add(kind(state)));
            }
        }

        boolean mayReplace(BlockPos pos, BlockState state) {
            if (Ground.natural(level, pos, state)) return true;
            Block block = state.getBlock();
            if (pos.equals(center) && (block instanceof AnchorCoreBlock || block instanceof RuinedCoreBlock)) return true;
            if (template != null && template.contains(pos)) return true;
            Set<Object> here = kinds.get(pos.subtract(center));
            return here != null && here.contains(kind(state));
        }
    }

    /** Banners, wool and concrete count the same whatever their color, so a captured anchor's structure is still its own. */
    static Object kind(BlockState state) {
        if (state.getBlock() instanceof BannerBlock) return "banner";
        if (state.is(BlockTags.WOOL)) return "wool";
        if (state.is(Tags.Blocks.CONCRETES)) return "concrete";
        return state.getBlock();
    }

    /** Clears natural blocks above the floor and fills in the ground under it, in one ring of columns. */
    static void clear(ServerLevel level, BlockPos center, Plan.Ring ring) {
        BlockState under = surface(level, center.below());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = -ring.outer(); x <= ring.outer(); x++) {
            for (int z = -ring.outer(); z <= ring.outer(); z++) {
                if (!ring.contains(x, z)) continue;
                int cx = center.getX() + x, cz = center.getZ() + z, floor = center.getY();
                for (int y = floor; y < floor + ring.height() + TREE_TOPS; y++) {
                    pos.set(cx, y, cz);
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir()) continue;
                    boolean tree = state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES);
                    if (y >= floor + ring.height() && !tree) continue;
                    if (Ground.natural(level, pos, state)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
                BlockState top = surface(level, new BlockPos(cx, floor - 1, cz));
                if (top == null) top = under != null ? under : bareGround(level);
                for (int y = floor - 1; y >= floor - FILL_DEPTH; y--) {
                    pos.set(cx, y, cz);
                    BlockState state = level.getBlockState(pos);
                    boolean hole = state.isAir() || state.canBeReplaced();
                    if (!hole) {
                        // The floor itself takes the land's own top block, where it is natural ground.
                        if (y == floor - 1 && !state.is(top.getBlock()) && Ground.ground(level, pos, state))
                            level.setBlock(pos, top, Block.UPDATE_CLIENTS);
                        break;
                    }
                    level.setBlock(pos, y == floor - 1 ? top : fill(top), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    /** The land's top block nearest this spot (grass, sand, snow...), looking down a little, or null. */
    @Nullable
    private static BlockState surface(ServerLevel level, BlockPos from) {
        BlockPos.MutableBlockPos pos = from.mutable();
        for (int i = 0; i < 8; i++, pos.move(0, -1, 0)) {
            BlockState state = level.getBlockState(pos);
            if (state.is(BlockTags.NYLIUM) || state.is(Blocks.NETHERRACK) || state.is(Blocks.SOUL_SAND) || state.is(Blocks.SOUL_SOIL)
                    || state.is(Blocks.BASALT) || state.is(Blocks.BLACKSTONE) || state.is(Blocks.END_STONE))
                return state.getBlock().defaultBlockState();
            if (state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.GRAVEL)) {
                return state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.ROOTED_DIRT)
                        ? Blocks.GRASS_BLOCK.defaultBlockState() : state.getBlock().defaultBlockState();
            }
            if (!state.isAir() && !state.canBeReplaced()) return null;
        }
        return null;
    }

    /** What goes under the top block: sandstone under sand, which would fall otherwise; dirt under the rest. */
    /** The ground to lay where there's none to copy: the dimension's own. */
    private static BlockState bareGround(ServerLevel level) {
        if (level.dimension() == Level.NETHER) return Blocks.NETHERRACK.defaultBlockState();
        if (level.dimension() == Level.END) return Blocks.END_STONE.defaultBlockState();
        return Blocks.GRASS_BLOCK.defaultBlockState();
    }

    private static BlockState fill(BlockState top) {
        if (top.is(Blocks.SAND)) return Blocks.SANDSTONE.defaultBlockState();
        if (top.is(Blocks.RED_SAND)) return Blocks.RED_SANDSTONE.defaultBlockState();
        if (top.is(Blocks.GRAVEL)) return Blocks.STONE.defaultBlockState();
        if (top.is(BlockTags.NYLIUM)) return Blocks.NETHERRACK.defaultBlockState();
        if (top.is(Blocks.SOUL_SAND)) return Blocks.SOUL_SOIL.defaultBlockState();
        if (top.is(Blocks.NETHERRACK) || top.is(Blocks.SOUL_SOIL) || top.is(Blocks.BASALT) || top.is(Blocks.BLACKSTONE)
                || top.is(Blocks.END_STONE)) return top;
        return Blocks.DIRT.defaultBlockState();
    }

    /** Places a layer's blocks, leaving out any that would go over something a player built. */
    static void place(ServerLevel level, BlockPos center, Plan plan, Mine mine, Set<BlockPos> placed) {
        plan.blocks().forEach((rel, state) -> {
            BlockPos pos = center.offset(rel);
            BlockState there = level.getBlockState(pos);
            if (there == state) return;
            if (!mine.mayReplace(pos, there)) return;
            level.setBlock(pos, state, Block.UPDATE_ALL);
            placed.add(pos);
        });
    }

    /** The capital's keep stands where the camp was: what is left of the camp outside it comes down. */
    private static void takeDownCamp(ServerLevel level, BlockPos center, Map<AnchorTier, Plan> plans, Set<BlockPos> placed) {
        plans.get(AnchorTier.CAMP).blocks().forEach((rel, state) -> {
            BlockPos pos = center.offset(rel);
            if (placed.contains(pos) || rel.getY() < 0) return;
            if (kind(level.getBlockState(pos)).equals(kind(state))) level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        });
    }

    private static void buildTemplate(ServerLevel level, Design design, BlockPos center, Mine mine, Set<BlockPos> placed) {
        StructureTemplate template = design.template();
        Vec3i size = template.getSize();
        clear(level, center, new Plan.Ring(-1, design.radius(), size.getY()));
        BlockPos origin = center.subtract(design.templateCore());
        StructurePlaceSettings settings = new StructurePlaceSettings()
                .addProcessor(new SpareBuilt(pos -> mine.mayReplace(pos, level.getBlockState(pos))));
        template.placeInWorld(level, origin, origin, settings, level.getRandom(), Block.UPDATE_ALL);
        for (BlockPos pos : BlockPos.betweenClosed(origin, origin.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1))) {
            placed.add(pos.immutable());
        }
    }

    /** Lets placed blocks join up with their neighbors: fences, panes and walls. */
    private static void settle(ServerLevel level, Set<BlockPos> placed) {
        for (BlockPos pos : placed) {
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            BlockState joined = Block.updateFromNeighbourShapes(state, level, pos);
            if (joined != state && !joined.isAir()) level.setBlock(pos, joined, Block.UPDATE_CLIENTS);
        }
    }

    // ------------------------------------------------------------------ room

    /**
     * Where near {@code pos} a structure reaching {@code radius} blocks from its core has room, nearest first: the core's
     * new position, on the ground. Null if nowhere within {@link #MAX_SHIFT} blocks.
     */
    @Nullable
    public static BlockPos room(ServerLevel level, BlockPos pos, int radius) {
        int reach = radius + MAX_SHIFT, side = 2 * reach + 1;
        Ground.Column[] columns = new Ground.Column[side * side];
        for (int x = -reach; x <= reach; x++) {
            for (int z = -reach; z <= reach; z++) {
                columns[(x + reach) * side + z + reach] = Ground.column(level, pos.getX() + x, pos.getZ() + z, pos.getY() - 1);
            }
        }
        List<int[]> shifts = new ArrayList<>();
        for (int x = -MAX_SHIFT; x <= MAX_SHIFT; x += SHIFT_STEP) {
            for (int z = -MAX_SHIFT; z <= MAX_SHIFT; z += SHIFT_STEP) shifts.add(new int[]{x, z});
        }
        shifts.sort(Comparator.comparingInt(s -> s[0] * s[0] + s[1] * s[1]));
        for (int[] shift : shifts) {
            Ground.Column middle = columns[(shift[0] + reach) * side + shift[1] + reach];
            if (middle.ground() == Integer.MIN_VALUE || middle.water() || middle.built()) continue;
            if (fits(columns, side, reach, shift[0], shift[1], radius, middle.ground())) {
                return new BlockPos(pos.getX() + shift[0], middle.ground() + 1, pos.getZ() + shift[1]);
            }
        }
        return null;
    }

    private static boolean fits(Ground.Column[] columns, int side, int reach, int sx, int sz, int radius, int ground) {
        int total = (2 * radius + 1) * (2 * radius + 1), wet = 0, steep = 0;
        for (int x = sx - radius; x <= sx + radius; x++) {
            for (int z = sz - radius; z <= sz + radius; z++) {
                Ground.Column column = columns[(x + reach) * side + z + reach];
                if (column.built()) return false;
                if (column.ground() == Integer.MIN_VALUE) return false;
                if (column.water()) wet++;
                int rise = Math.abs(column.ground() - ground);
                if (rise > CLIFF) return false;
                if (rise > STEEP) steep++;
            }
        }
        return wet * 10 <= total && steep * 5 <= total;
    }
}
