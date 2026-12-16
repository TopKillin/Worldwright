package com.example.worldwright.faction;

import com.example.worldwright.ModAttachments;
import com.example.worldwright.link.MobwrightLink;
import net.minecraft.world.entity.player.Player;

import javax.annotation.Nullable;

/**
 * The faction a player sides with. M1 is single player first: players don't run factions, they pledge to one.
 * Anchor cores they place are founded for it, and they can capture anchors of its enemies.
 * With Mobwright installed, siding with one of its factions needs friendly standing with it.
 */
public final class Pledges {
    private Pledges() {}

    /** Null if the player has no pledge, or the faction is gone. */
    @Nullable
    public static Faction of(Player player) {
        if (player.getServer() == null || !player.hasData(ModAttachments.PLEDGE)) return null;
        String id = player.getData(ModAttachments.PLEDGE);
        return id.isEmpty() ? null : FactionRegistry.get(player.getServer()).get(id);
    }

    /** Null clears it. */
    public static void set(Player player, @Nullable Faction faction) {
        if (faction == null) player.removeData(ModAttachments.PLEDGE);
        else player.setData(ModAttachments.PLEDGE, faction.id());
    }

    /** Why a player may not side with a faction, or null if they may. */
    @Nullable
    public static String refusal(Player player, Faction faction) {
        String standing = MobwrightLink.standing(player, faction);
        if (standing == null || standing.equals("FRIENDLY")) return null;
        return faction.name() + " doesn't trust you enough yet: you need friendly standing with them";
    }

    /** "player:<uuid>", for the chronicle. */
    public static String cause(Player player) {
        return "player:" + player.getUUID();
    }
}
