package com.example.worldwright.structure;

import com.example.worldwright.anchor.AnchorTier;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BannerBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * Worldwright's own structures, one layer per tier, all of plain vanilla blocks. The core is always in the middle and
 * every gate faces south (+z). Sizes: camp 11 × 11, outpost 17, village 27, fortress 35, capital 45.
 * The shapes are the same in every dimension; {@link Materials} says what they are made of there.
 * <ul>
 *     <li>Camp: three tents of the faction's color around a campfire, and its banner by the core.</li>
 *     <li>Outpost: a ring wall (of logs in the Overworld) with a gate and banners, and a lookout platform with a ladder.</li>
 *     <li>Village: four small houses in the corners, and an outer wall like the outpost's with a gate.</li>
 *     <li>Fortress: a stone wall with battlements, corner towers and a gatehouse.</li>
 *     <li>Capital: a stone wall with corner and side towers and a gatehouse, and a keep around the core where the camp
 *     stood.</li>
 * </ul>
 */
public final class Layouts {
    /** How far from the core each tier's structure reaches. */
    public static int radius(AnchorTier tier) {
        return switch (tier) {
            case CAMP -> 5;
            case OUTPOST -> 8;
            case VILLAGE -> 13;
            case FORTRESS -> 17;
            case CAPITAL -> 22;
        };
    }

    /**
     * What structures are made of in a dimension.
     *
     * @param cloth the kind of block tents are made of, which comes in every dye: "wool" or "concrete"
     * @param wall  the ring walls of outposts and villages
     * @param log   posts and benches: a pillar, so it can lie on its side
     * @param stone the walls and towers of fortresses and capitals
     * @param store what lies about in a camp
     */
    public record Materials(String cloth, BlockState wall, BlockState log, BlockState planks, BlockState slab, BlockState fence,
                            BlockState door, BlockState stone, BlockState path, BlockState store) {
        public static final Materials OVERWORLD = of("wool", Blocks.OAK_LOG, Blocks.OAK_LOG, Blocks.OAK_PLANKS, Blocks.OAK_SLAB,
                Blocks.OAK_FENCE, Blocks.OAK_DOOR, Blocks.STONE_BRICKS, Blocks.DIRT_PATH, Blocks.HAY_BLOCK);
        /** Nothing in it burns, so a ghast's fire can't take it down. Tents are concrete, to keep the faction's color. */
        public static final Materials NETHER = of("concrete", Blocks.POLISHED_BLACKSTONE_BRICKS, Blocks.CRIMSON_STEM, Blocks.CRIMSON_PLANKS,
                Blocks.CRIMSON_SLAB, Blocks.NETHER_BRICK_FENCE, Blocks.CRIMSON_DOOR, Blocks.NETHER_BRICKS, Blocks.POLISHED_BLACKSTONE,
                Blocks.BARREL);
        public static final Materials END = of("wool", Blocks.PURPUR_PILLAR, Blocks.PURPUR_PILLAR, Blocks.PURPUR_BLOCK, Blocks.PURPUR_SLAB,
                Blocks.END_STONE_BRICK_WALL, Blocks.BIRCH_DOOR, Blocks.END_STONE_BRICKS, Blocks.PURPUR_BLOCK, Blocks.BARREL);

        private static Materials of(String cloth, Block wall, Block log, Block planks, Block slab, Block fence, Block door, Block stone,
                                    Block path, Block store) {
            return new Materials(cloth, wall.defaultBlockState(), log.defaultBlockState(), planks.defaultBlockState(),
                    slab.defaultBlockState(), fence.defaultBlockState(), door.defaultBlockState(), stone.defaultBlockState(),
                    path.defaultBlockState(), store.defaultBlockState());
        }

        /** The Overworld's for any dimension without its own. */
        public static Materials in(ResourceKey<Level> dimension) {
            if (dimension == Level.NETHER) return NETHER;
            if (dimension == Level.END) return END;
            return OVERWORLD;
        }
    }

    /**
     * The faction's colors in blocks, and what the rest is made of.
     *
     * @param cloth  tent cloth
     * @param banner a standing banner, facing south
     */
    public record Style(BlockState cloth, BlockState banner, Materials materials) {
        /** The dye nearest to a faction's 0xRRGGBB color, in a dimension's materials. */
        public static Style of(int rgb, Materials materials) {
            DyeColor best = DyeColor.WHITE;
            double bestDistance = Double.MAX_VALUE;
            for (DyeColor dye : DyeColor.values()) {
                int c = dye.getTextureDiffuseColor();
                double dr = (c >> 16 & 255) - (rgb >> 16 & 255), dg = (c >> 8 & 255) - (rgb >> 8 & 255), db = (c & 255) - (rgb & 255);
                double distance = dr * dr + dg * dg + db * db;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = dye;
                }
            }
            return new Style(block(best.getName() + "_" + materials.cloth()).defaultBlockState(),
                    block(best.getName() + "_banner").defaultBlockState().setValue(BannerBlock.ROTATION, 0), materials);
        }

        private static Block block(String path) {
            return BuiltInRegistries.BLOCK.get(ResourceLocation.withDefaultNamespace(path));
        }
    }

    private Layouts() {}

    /** The layer this tier adds to the ones before it. */
    public static Plan layer(AnchorTier tier, Style style) {
        return switch (tier) {
            case CAMP -> camp(style);
            case OUTPOST -> outpost(style);
            case VILLAGE -> village(style);
            case FORTRESS -> fortress(style);
            case CAPITAL -> capital(style);
        };
    }

    // ------------------------------------------------------------------ camp

    static Plan camp(Style style) {
        Plan plan = new Plan().clear(-1, 5, 4);
        plan.set(0, 0, 2, Blocks.CAMPFIRE.defaultBlockState());
        plan.set(0, 0, -1, style.banner());
        // Tents west and east, running north to south; one north, running west to east.
        for (int z = -1; z <= 1; z++) {
            for (int side : new int[]{-1, 1}) {
                plan.set(side * 5, 0, z, style.cloth()).set(side * 3, 0, z, style.cloth()).set(side * 4, 1, z, style.cloth());
            }
        }
        for (int x = -1; x <= 1; x++) {
            plan.set(x, 0, -5, style.cloth()).set(x, 0, -3, style.cloth()).set(x, 1, -4, style.cloth());
        }
        plan.set(-4, 0, -1, Blocks.BARREL.defaultBlockState()).set(4, 0, 1, Blocks.BARREL.defaultBlockState())
                .set(1, 0, -4, Blocks.BARREL.defaultBlockState());
        // Seats by the fire, and a little store.
        BlockState bench = style.materials().log().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z);
        plan.set(-2, 0, 2, bench).set(2, 0, 2, bench);
        plan.set(3, 0, -3, style.materials().store());
        path(plan, 4, 5, style);
        return plan;
    }

    // ------------------------------------------------------------------ outpost

    static Plan outpost(Style style) {
        Plan plan = new Plan().clear(5, 8, 7);
        ring(plan, 8, 0, 2, style.materials().wall());
        gatePosts(plan, 8, 3, style);
        // A lookout in the north-west corner: three posts, a ladder, a platform with a railing.
        for (int[] post : new int[][]{{-7, -7}, {-6, -7}, {-7, -6}}) {
            for (int y = 0; y <= 3; y++) plan.set(post[0], y, post[1], style.materials().log());
        }
        for (int y = 0; y <= 4; y++) plan.set(-6, y, -6, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.SOUTH));
        for (int x = -8; x <= -6; x++) {
            for (int z = -8; z <= -6; z++) {
                if (x == -6 && z == -6) continue; // the ladder comes up here
                plan.set(x, 4, z, style.materials().planks());
                if (x == -8 || z == -8) plan.set(x, 5, z, style.materials().fence());
            }
        }
        path(plan, 6, 8, style);
        return plan;
    }

    // ------------------------------------------------------------------ village

    static Plan village(Style style) {
        Plan plan = new Plan().clear(8, 13, 6);
        for (int sx : new int[]{-1, 1}) {
            for (int sz : new int[]{-1, 1}) house(plan, sx, sz, style.materials());
        }
        ring(plan, 13, 0, 3, style.materials().wall());
        gatePosts(plan, 13, 4, style);
        path(plan, 9, 13, style);
        return plan;
    }

    /** A small house filling the band's corner (9 to 12 out on both axes), its door on the side facing along the band. */
    private static void house(Plan plan, int sx, int sz, Materials materials) {
        for (int a = 9; a <= 12; a++) {
            for (int b = 9; b <= 12; b++) {
                int x = sx * a, z = sz * b;
                boolean edge = a == 9 || a == 12 || b == 9 || b == 12;
                boolean corner = (a == 9 || a == 12) && (b == 9 || b == 12);
                plan.set(x, -1, z, materials.planks());
                for (int y = 0; y <= 2; y++) plan.set(x, y, z, edge ? (corner ? materials.log() : materials.planks()) : Blocks.AIR.defaultBlockState());
                plan.set(x, 3, z, materials.slab());
            }
        }
        // The door is in the wall nearest the middle on x, opening onto the band beside the house; the window looks
        // onto the band on z. The other two walls face the village wall.
        Direction facing = sx > 0 ? Direction.WEST : Direction.EAST;
        BlockState door = materials.door().setValue(DoorBlock.FACING, facing);
        plan.set(sx * 9, 0, sz * 10, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        plan.set(sx * 9, 1, sz * 10, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        plan.set(sx * 11, 1, sz * 9, Blocks.GLASS_PANE.defaultBlockState());
        plan.set(sx * 11, 0, sz * 11, Blocks.BARREL.defaultBlockState());
    }

    // ------------------------------------------------------------------ fortress

    static Plan fortress(Style style) {
        Plan plan = new Plan().clear(13, 17, 9);
        ring(plan, 17, 0, 4, style.materials().stone());
        // Over the gate the wall goes on.
        for (int x = -1; x <= 1; x++) for (int y = 3; y <= 4; y++) plan.set(x, y, 17, style.materials().stone());
        battlements(plan, 17, 5, style);
        for (int sx : new int[]{-1, 1}) for (int sz : new int[]{-1, 1}) tower(plan, sx * 16, sz * 16, 7, style);
        for (int sx : new int[]{-1, 1}) {
            tower(plan, sx * 3, 16, 6, style);
            plan.set(sx * 3, 7, 16, style.banner());
        }
        path(plan, 14, 17, style);
        return plan;
    }

    // ------------------------------------------------------------------ capital

    static Plan capital(Style style) {
        Plan plan = new Plan().clear(17, 22, 12).clear(-1, 5, 11);
        plan.replacesCamp = true;
        ring(plan, 22, 0, 5, style.materials().stone());
        for (int x = -1; x <= 1; x++) for (int y = 3; y <= 5; y++) plan.set(x, y, 22, style.materials().stone());
        battlements(plan, 22, 6, style);
        for (int sx : new int[]{-1, 1}) for (int sz : new int[]{-1, 1}) tower(plan, sx * 21, sz * 21, 9, style);
        tower(plan, -21, 0, 9, style);
        tower(plan, 21, 0, 9, style);
        tower(plan, 0, -21, 9, style);
        for (int sx : new int[]{-1, 1}) {
            tower(plan, sx * 3, 21, 8, style);
            plan.set(sx * 3, 9, 21, style.banner());
        }
        keep(plan, style);
        path(plan, 18, 22, style);
        // Where the camp's path was, the keep's door now leads out.
        path(plan, 5, 5, style);
        return plan;
    }

    /** A square keep of stone around the core, with a door to the south, windows and the faction's banner on top. */
    private static void keep(Plan plan, Style style) {
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                boolean wall = Math.abs(x) == 4 || Math.abs(z) == 4;
                plan.set(x, -1, z, style.materials().stone());
                for (int y = 0; y <= 7; y++) {
                    if (x == 0 && z == 0 && y == 0) continue; // the core
                    plan.set(x, y, z, wall ? style.materials().stone() : air);
                }
                plan.set(x, 8, z, style.materials().stone());
                if (wall && (x + z) % 2 == 0) plan.set(x, 9, z, style.materials().stone());
            }
        }
        BlockState door = style.materials().door().setValue(DoorBlock.FACING, Direction.SOUTH);
        plan.set(0, 0, 4, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        plan.set(0, 1, 4, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        for (int[] window : new int[][]{{-4, 0}, {4, 0}, {0, -4}}) plan.set(window[0], 2, window[1], Blocks.GLASS_PANE.defaultBlockState());
        for (int[] window : new int[][]{{-4, 0}, {4, 0}, {0, -4}, {0, 4}}) plan.set(window[0], 5, window[1], Blocks.GLASS_PANE.defaultBlockState());
        plan.set(0, 9, 0, style.banner());
        plan.set(0, 3, 0, Blocks.LANTERN.defaultBlockState());
        plan.set(0, 2, 0, style.materials().log());
        plan.set(0, 1, 0, style.materials().log());
    }

    // ------------------------------------------------------------------ parts

    /** A wall all the way round at {@code d} from the core, from {@code bottom} to {@code top}, with a gate in the south. */
    private static void ring(Plan plan, int d, int bottom, int top, BlockState block) {
        for (int i = -d; i <= d; i++) {
            for (int y = bottom; y <= top; y++) {
                plan.set(i, y, -d, block).set(-d, y, i, block).set(d, y, i, block);
                boolean gate = Math.abs(i) <= 1 && y <= 2;
                if (!gate) plan.set(i, y, d, block);
            }
        }
    }

    /** Every other block along the top of a wall at {@code d}. */
    private static void battlements(Plan plan, int d, int y, Style style) {
        BlockState stone = style.materials().stone();
        for (int i = -d; i <= d; i++) {
            if (Math.floorMod(i, 2) != 0) continue;
            plan.set(i, y, -d, stone).set(-d, y, i, stone).set(d, y, i, stone).set(i, y, d, stone);
        }
    }

    /** A 3 × 3 stone tower centered at (x, z), {@code top} high, with battlements on its corners. */
    private static void tower(Plan plan, int x, int z, int top, Style style) {
        BlockState stone = style.materials().stone();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int y = 0; y <= top; y++) plan.set(x + dx, y, z + dz, stone);
                if (dx != 0 && dz != 0) plan.set(x + dx, top + 1, z + dz, stone);
            }
        }
    }

    /** Banners on the posts beside a gate in the wall at {@code d}. */
    private static void gatePosts(Plan plan, int d, int y, Style style) {
        plan.set(-2, y, d, style.banner()).set(2, y, d, style.banner());
    }

    /** The path to the south gate, three wide, from {@code from} to {@code to} out from the core. */
    private static void path(Plan plan, int from, int to, Style style) {
        for (int z = from; z <= to; z++) for (int x = -1; x <= 1; x++) plan.set(x, -1, z, style.materials().path());
    }
}
