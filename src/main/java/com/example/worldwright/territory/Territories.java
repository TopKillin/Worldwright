package com.example.worldwright.territory;

import com.example.worldwright.anchor.ConflictRules;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.expansion.SeatData;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/** The life of factions: things that touch the registry, every dimension and the chronicle at once. */
public final class Territories {
    private Territories() {}

    /** Creates and logs a faction. Null if the id is taken or not valid. */
    @Nullable
    public static Faction createFaction(MinecraftServer server, String id, String name, String cause) {
        Faction faction = FactionRegistry.get(server).create(id, name);
        if (faction != null) {
            ServerLevel overworld = server.overworld();
            Chronicle.write(overworld, Chronicle.entry(overworld, Chronicle.FACTION_CREATED).faction(id).cause(cause));
        }
        return faction;
    }

    /** Clears the faction's land in every dimension, then removes it. Returns how many anchors became ruins. */
    public static int removeFaction(MinecraftServer server, Faction faction) {
        return removeFaction(server, faction, Chronicle.COMMAND);
    }

    public static int removeFaction(MinecraftServer server, Faction faction, String cause) {
        int ruined = 0;
        for (ServerLevel level : server.getAllLevels()) ruined += TerritoryData.get(level).forgetFaction(faction.id(), faction.index());
        FactionRegistry.get(server).remove(faction.id());
        SeatData.get(server).forget(faction.id());
        com.example.worldwright.expansion.FollowData.get(server).forget(faction.id());
        ServerLevel overworld = server.overworld();
        Chronicle.write(overworld, Chronicle.entry(overworld, Chronicle.FACTION_REMOVED).faction(faction.id())
                .number("ruined", ruined).cause(cause));
        return ruined;
    }

    /** Anchors the faction owns, across all dimensions. */
    public static int anchorCount(MinecraftServer server, Faction faction) {
        int count = 0;
        for (ServerLevel level : server.getAllLevels()) count += TerritoryData.get(level).countOwnedBy(faction.id());
        return count;
    }

    /**
     * Call after a faction gained or lost an anchor. A faction with none left becomes fallen;
     * a fallen faction that gets one back is restored. Both are logged.
     */
    public static void updateFallen(MinecraftServer server, @Nullable String factionId, String cause) {
        if (factionId == null) return;
        FactionRegistry registry = FactionRegistry.get(server);
        Faction faction = registry.get(factionId);
        if (faction == null) return;
        ServerLevel overworld = server.overworld();
        boolean hasAnchors = anchorCount(server, faction) > 0;
        if (!hasAnchors && !faction.isFallen()) {
            registry.setFallenSince(faction, overworld.getGameTime());
            Chronicle.write(overworld, Chronicle.entry(overworld, Chronicle.FACTION_FALLEN).faction(factionId).cause(cause));
        } else if (hasAnchors && faction.isFallen()) {
            registry.setFallenSince(faction, Faction.NOT_FALLEN);
            Chronicle.write(overworld, Chronicle.entry(overworld, Chronicle.FACTION_RESTORED).faction(factionId).cause(cause));
        }
    }

    /**
     * Removes factions that have been fallen for longer than the config allows, to save space.
     * Factions from Mobwright stay, because Mobwright owns them. Returns how many were removed.
     */
    public static int removeLongFallen(MinecraftServer server) {
        long now = server.overworld().getGameTime();
        long allowed = ConflictRules.current().fallenTicks();
        List<Faction> expired = new ArrayList<>();
        for (Faction faction : FactionRegistry.get(server).all()) {
            if (faction.isFallen() && faction.source() != Faction.Source.MOBWRIGHT && now - faction.fallenSince() >= allowed) {
                expired.add(faction);
            }
        }
        for (Faction faction : expired) removeFaction(server, faction, Chronicle.SIM);
        return expired.size();
    }
}
