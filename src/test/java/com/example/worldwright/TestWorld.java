package com.example.worldwright;

import net.minecraft.server.MinecraftServer;

import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

/** Runs test code on the game's own thread, with the worlds loaded. */
public final class TestWorld {
    private TestWorld() {}

    public interface Work {
        void run() throws Exception;
    }

    public static void run(MinecraftServer server, Work work) {
        call(server, () -> {
            work.run();
            return null;
        });
    }

    public static <T> T call(MinecraftServer server, Callable<T> work) {
        return server.submit(() -> {
            try {
                loadWorlds(server);
                return work.call();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }).orTimeout(60, TimeUnit.SECONDS).join(); // a crashed game server fails the test instead of hanging it
    }

    /** NeoForge's test server starts without any worlds. The first test that needs one loads them. */
    private static void loadWorlds(MinecraftServer server) throws ReflectiveOperationException {
        if (server.overworld() != null) return;
        Method loadLevel = MinecraftServer.class.getDeclaredMethod("loadLevel");
        loadLevel.setAccessible(true);
        loadLevel.invoke(server);
        server.markWorldsDirty(); // otherwise the server keeps ticking its old, empty list of worlds
    }
}
