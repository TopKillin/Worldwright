package com.example.worldwright.anchor;

import com.example.worldwright.TestWorld;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.faction.Pledges;
import com.example.worldwright.territory.Territories;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(EphemeralTestServerProvider.class)
class ContainerRaidsTest {
    @Test
    void onlyEnemiesRaidAndOnlyOnce(MinecraftServer server) {
        TestWorld.run(server, () -> {
            ServerLevel level = server.overworld();
            Faction owner = Territories.createFaction(server, "loot_owner", "Loot Owner", Chronicle.COMMAND);
            Faction enemy = Territories.createFaction(server, "loot_enemy", "Loot Enemy", Chronicle.COMMAND);
            FactionRegistry.get(server).setEnemies(owner, enemy, true);
            BlockPos core = new BlockPos(41000, 64, -41000);
            Anchor anchor = Conflicts.found(level, core, "Loot Camp", owner, AnchorTier.CAMP, true, Chronicle.COMMAND);
            FakePlayer player = FakePlayerFactory.getMinecraft(level);

            Pledges.set(player, owner);
            assertNull(ContainerRaids.enemyAnchorNear(level, core.east(5), player, 16), "your own faction's anchor");
            Pledges.set(player, null);
            assertNull(ContainerRaids.enemyAnchorNear(level, core.east(5), player, 16), "siding with no one");
            Pledges.set(player, enemy);
            assertNull(ContainerRaids.enemyAnchorNear(level, core.east(20), player, 16), "too far away");
            assertSame(anchor, ContainerRaids.enemyAnchorNear(level, core.east(5), player, 16));

            float strength = anchor.strength();
            ContainerRaids.raid(level, player, anchor.id());
            assertEquals(AnchorState.RAIDED, anchor.state());
            assertEquals(strength - ConflictRules.DEFAULTS.raidStrengthLoss(), anchor.strength(), 0.01);
            ContainerRaids.raid(level, player, anchor.id());
            assertEquals(strength - ConflictRules.DEFAULTS.raidStrengthLoss(), anchor.strength(), 0.01, "not raided again while raided");

            Pledges.set(player, null);
            Conflicts.remove(level, anchor, Chronicle.COMMAND);
            Territories.removeFaction(server, owner);
            Territories.removeFaction(server, enemy);
        });
    }
}
