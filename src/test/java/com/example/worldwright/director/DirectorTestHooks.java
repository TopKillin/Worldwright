package com.example.worldwright.director;

import com.example.worldwright.TestWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;

import static org.junit.jupiter.api.Assertions.fail;

/** For tests in other packages: the director's stand-in for Mobwright, and chunks kept running. */
public final class DirectorTestHooks {
    private DirectorTestHooks() {}

    /** Spawns ordinary mobs by their ids ("minecraft:villager") where Mobwright would spawn its own. */
    public static void useOrdinaryMobs() {
        Director.spawner = (level, id, position, yaw) -> {
            Entity entity = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(id)).create(level);
            if (entity == null) return null;
            entity.moveTo(position.x, position.y, position.z, yaw, 0);
            return level.addFreshEntity(entity) ? entity : null;
        };
    }

    public static void stop() {
        Director.spawner = null;
    }

    /** Keeps the chunks within {@code radius} chunks of a spot loaded with their entities running, as around a real player. */
    public static void keepLoaded(MinecraftServer server, BlockPos center, int radius, boolean on) throws InterruptedException {
        TestWorld.run(server, () -> {
            for (int x = -radius; x <= radius; x++)
                for (int z = -radius; z <= radius; z++) server.overworld().setChunkForced((center.getX() >> 4) + x, (center.getZ() >> 4) + z, on);
        });
        if (!on) return;
        for (int i = 0; i < 400; i++) {
            if (TestWorld.call(server, () -> {
                for (int x = -radius; x <= radius; x++)
                    for (int z = -radius; z <= radius; z++)
                        if (!server.overworld().isPositionEntityTicking(center.offset(x * 16, 0, z * 16))) return false;
                return true;
            })) return;
            Thread.sleep(50);
        }
        fail("the chunks at " + center + " never started running");
    }
}
