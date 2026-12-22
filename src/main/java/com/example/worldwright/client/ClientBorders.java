package com.example.worldwright.client;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.network.CellsPayload;
import com.example.worldwright.structure.Floors;
import com.example.worldwright.territory.Borders;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Vector3f;

import java.util.List;

/**
 * The border overlay (/ww borders): particle lines in the owner's color, just inside the edge of claimed land where it
 * meets different land, near the player. The server sends the cells; this only draws them.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID, value = Dist.CLIENT)
public final class ClientBorders {
    /** How often the lines are drawn. Dust lasts about as long, so the lines look steady. */
    private static final int STEP = 10;
    /** Lines are drawn only this far from the player, in blocks. */
    private static final double RANGE = 40;
    /** Blocks between particles along a line. */
    private static final double SPACING = 1.5;
    /** How far inside its own cell a line sits, so two owners' lines side by side don't overlap. */
    private static final double INSET = 0.5;

    private static CellsPayload cells = CellsPayload.off();
    private static List<Borders.Edge> edges = List.of();

    private ClientBorders() {}

    public static void receive(CellsPayload payload) {
        cells = payload;
        edges = Borders.edges(payload);
    }

    @SubscribeEvent
    static void tick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        ClientLevel level = minecraft.level;
        if (cells.isOff() || edges.isEmpty() || player == null || level == null || minecraft.isPaused()) return;
        if (level.getGameTime() % STEP != 0) return;

        int blocks = cells.cellBlocks();
        double px = player.getX(), pz = player.getZ(), rangeSqr = RANGE * RANGE;
        boolean ceiling = Floors.hasCeiling(level);
        int feet = player.getBlockY();
        for (Borders.Edge edge : edges) {
            int minX = (cells.centerX() + edge.gx() - CellsPayload.REACH) * blocks;
            int minZ = (cells.centerZ() + edge.gz() - CellsPayload.REACH) * blocks;
            // The line runs along x (north/south sides) or along z (west/east sides).
            boolean alongX = edge.side() == Borders.Side.NORTH || edge.side() == Borders.Side.SOUTH;
            double fixed = switch (edge.side()) {
                case NORTH -> minZ + INSET;
                case SOUTH -> minZ + blocks - INSET;
                case WEST -> minX + INSET;
                case EAST -> minX + blocks - INSET;
            };
            // Skip a whole line that is out of range.
            double gap = alongX ? Math.abs(fixed - pz) : Math.abs(fixed - px);
            if (gap > RANGE) continue;

            int rgb = edge.color();
            DustParticleOptions dust = new DustParticleOptions(
                    new Vector3f((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f), 1.5f);
            double start = alongX ? minX : minZ;
            for (double t = start + SPACING / 2; t < start + blocks; t += SPACING) {
                double x = alongX ? t : fixed, z = alongX ? fixed : t;
                double dx = x - px, dz = z - pz;
                if (dx * dx + dz * dz > rangeSqr) continue;
                int y;
                if (ceiling) {
                    // Under a roof: on the floor nearest the player's feet.
                    int floor = Floors.floor(level, (int) Math.floor(x), (int) Math.floor(z), feet - 1, 2);
                    if (floor == Floors.NONE) continue;
                    y = floor + 1;
                } else {
                    y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(x), (int) Math.floor(z));
                }
                if (y <= level.getMinBuildHeight()) continue; // chunk not loaded
                level.addParticle(dust, x, y + 0.2, z, 0, 0, 0);
            }
        }
    }

    @SubscribeEvent
    static void loggedOut(ClientPlayerNetworkEvent.LoggingOut event) {
        receive(CellsPayload.off());
    }
}
