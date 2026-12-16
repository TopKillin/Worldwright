package com.example.worldwright.command;

import net.minecraft.server.MinecraftServer;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(EphemeralTestServerProvider.class)
class ConflictCommandTest {
    @Test
    void historyNamesWhoDidIt(MinecraftServer server) {
        assertEquals("Bandit", ConflictCommand.causeName(server, "npc:minecraft:vindicator#Bandit"));
        assertEquals("Vindicator", ConflictCommand.causeName(server, "npc:minecraft:vindicator"), "older entries");
        assertEquals("spell raidhere", ConflictCommand.causeName(server, "spell:raidhere"));
        assertNull(ConflictCommand.causeName(server, "command"));
        assertNull(ConflictCommand.causeName(server, "sim"));
        assertNull(ConflictCommand.causeName(server, null));
    }
}
