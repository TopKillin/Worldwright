package com.example.worldwright.territory;

import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/** Things that touch the registry and every dimension at once. */
public final class Territories {
    private Territories() {}

    /** Clears the faction's land in every dimension, then removes it. Returns how many anchors became ruins. */
    public static int removeFaction(MinecraftServer server, Faction faction) {
        int ruined = 0;
        for (ServerLevel level : server.getAllLevels()) ruined += TerritoryData.get(level).forgetFaction(faction.id(), faction.index());
        FactionRegistry.get(server).remove(faction.id());
        return ruined;
    }

    /** Anchors the faction owns, across all dimensions. */
    public static int anchorCount(MinecraftServer server, Faction faction) {
        int count = 0;
        for (ServerLevel level : server.getAllLevels()) count += TerritoryData.get(level).countOwnedBy(faction.id());
        return count;
    }
}
