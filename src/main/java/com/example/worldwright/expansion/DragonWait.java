package com.example.worldwright.expansion;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.end.EndDragonFight;

import javax.annotation.Nullable;

/**
 * The End is left to the dragon until it has been killed once: factions take no expansion turns there and the
 * director sends no one. Their seats are founded from the start, beside End cities that nobody reaches before the
 * dragon is dead anyway. The End's centre is always kept clear ({@link Sites#keptClear}).
 */
public final class DragonWait {
    /** For tests: whether to treat the dragon as killed, or null to ask the End. */
    @Nullable
    private static volatile Boolean killedForTests;

    private DragonWait() {}

    /** Whether factions wait in this dimension: it is the End and its dragon has never been killed. */
    public static boolean waits(ServerLevel level) {
        if (level.dimension() != Level.END) return false;
        Boolean forced = killedForTests;
        if (forced != null) return !forced;
        EndDragonFight fight = level.getDragonFight();
        // An End without a dragon fight (changed by a mod or a data pack) has nothing to wait for.
        return fight != null && !fight.hasPreviouslyKilledDragon();
    }

    /** For tests: treat the dragon as killed (true), alive (false), or ask the End again (null). */
    public static void pretendKilled(@Nullable Boolean killed) {
        killedForTests = killed;
    }
}
